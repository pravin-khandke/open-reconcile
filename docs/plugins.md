# Writing a file-type plugin

A plugin teaches open-reconcile to read one more bank file format. It is a Java JAR that turns a file
into payment, invoice or customer records. The core application does not change.

## Trust and limits

Plugins run inside the application process with full JVM permissions. There is no sandbox. Install
only plugins you trust. By design a plugin can only return records: it gets no database access, no
Spring context and no approval access. What it returns goes through the normal import pipeline, so it
cannot skip duplicate detection or human review.

## Steps

1. Add the `open-reconcile-plugin-api` dependency with `provided` scope.
2. Implement `com.openreconcile.plugin.api.FileTypePlugin`.
3. List your class in `META-INF/services/com.openreconcile.plugin.api.FileTypePlugin`.
4. Build the jar and copy it into the `plugins` folder (`/data/plugins` in the container, or whatever
   the `PLUGIN_PATH` setting says).
5. Restart the application, or trigger a plugin reload.
6. Check the admin plugin list. A jar that failed to load is listed with its error. Plugins are
   enabled by default and an admin can disable each one.

## pom.xml

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.example</groupId>
  <artifactId>example-bank-plugin</artifactId>
  <version>1.0.0</version>
  <packaging>jar</packaging>

  <properties>
    <maven.compiler.release>21</maven.compiler.release>
  </properties>

  <dependencies>
    <dependency>
      <groupId>com.openreconcile</groupId>
      <artifactId>open-reconcile-plugin-api</artifactId>
      <version>0.1.0-SNAPSHOT</version>
      <scope>provided</scope>
    </dependency>
  </dependencies>
</project>
```

Put any other library your plugin needs inside the jar (for example with the Maven Shade plugin).
The plugin-api classes must not be bundled, the application supplies them.

## Example plugin

`src/main/java/com/example/ExampleBankPlugin.java` reads a simple semicolon separated file with
`date;amount;reference` lines:

```java
package com.example;

import com.openreconcile.plugin.api.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public class ExampleBankPlugin implements FileTypePlugin {
    public String id() { return "example-bank"; }
    public String name() { return "Example Bank statement"; }
    public String version() { return "1.0.0"; }

    public boolean supports(FileSample sample) {
        return sample.filename().toLowerCase().endsWith(".exb");
    }

    public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
        String currency = ctx.options().getOrDefault("currency", "USD");
        List<PaymentRecord> payments = new ArrayList<>();
        int line = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String text;
            while ((text = r.readLine()) != null) {
                line++;
                if (text.isBlank()) continue;
                String[] f = text.split(";");
                if (f.length < 3) throw new ParseException("expected date;amount;reference", line);
                BigDecimal amount = new BigDecimal(f[1].trim());
                Direction dir = amount.signum() < 0 ? Direction.DEBIT : Direction.CREDIT;
                payments.add(new PaymentRecord(amount.abs(), currency, LocalDate.parse(f[0].trim()),
                        f[2].trim(), null, null, f[2].trim(), null, dir, false, null, "STATEMENT"));
            }
        } catch (IOException | RuntimeException e) {
            throw new ParseException("cannot read file: " + e.getMessage(), line, e);
        }
        return ParseResult.ofPayments(payments);
    }
}
```

`src/main/resources/META-INF/services/com.openreconcile.plugin.api.FileTypePlugin` holds one line:

```
com.example.ExampleBankPlugin
```

Build with `mvn package` and copy `target/example-bank-plugin-1.0.0.jar` into the plugins folder.

## Rules the loader follows

- Every jar gets its own class loader. The plugin-api classes are shared with the application.
- `id()` must be unique across all plugins, built-in ones included. A second plugin with the same
  id is listed with an error and not used.
- `supports` should look only at the file name and the first bytes. If it throws, the plugin is
  skipped for that file. When several plugins support a file, the one with the lowest id wins.
- Fill `returnEntry` for returned or reversed items so the import pipeline can handle them.
- A bad jar, a missing service file or a constructor that throws never stops the application.

# Writing a file-type plugin

A plugin teaches open-reconcile to read one more bank file format. It is a Java JAR that turns a file
into payment, invoice or customer records. The core application does not change.

## Trust and limits

Plugins are not sandboxed. A plugin runs inside the application process with the same operating
system permissions as the application. It can read environment variables, which include the database
URL and password, open files and network connections, and write to the database if it finds a way to.
The JVM no longer offers a practical way to stop that. Install only plugins you trust and have reviewed.

What the application does:

- A plugin only gets an input stream and options, and returns records. It receives no database
  access, no Spring context and no approval access.
- A plugin cannot see the application's classes. Its class loader shows only the Java platform
  (`java.*`, `javax.*`, `jdk.*`), `com.openreconcile.plugin.api.*` and `org.slf4j.*`. Everything else,
  including Spring, POI and Jackson, is not visible, so a plugin must bundle every library it needs
  inside its jar. This avoids version clashes. It is not a security boundary.
- What a plugin returns goes through the normal import pipeline: duplicate detection, return entry
  handling and human review. That protection holds for plugins that behave. A plugin that actively
  misbehaves is not stopped by it.
- Ordinary failures are contained. An exception or error from `parse` becomes an import error that
  names the plugin. A `supports` that throws, recurses forever or takes more than a few seconds counts
  as "no". A result with invalid payments (missing amount, currency or date, or a negative amount with
  a direction) or more than 200,000 records is refused.

## Steps

1. Install the API into your local Maven repository, from a checkout of this repository:
   `mvn -pl plugin-api -am install`. Then add the `open-reconcile-plugin-api` dependency with
   `provided` scope.
2. Implement `com.openreconcile.plugin.api.FileTypePlugin`.
3. List your class in `META-INF/services/com.openreconcile.plugin.api.FileTypePlugin`.
4. Build the jar and copy it into the `plugins` folder (`/data/plugins` in the container, or whatever
   the `PLUGIN_PATH` setting says).
5. Restart the application. Plugins are read at startup.
6. Check the log. Each jar is reported as loaded or failed, with the reason for a failure. A plugin
   that fails to load never stops the application.

Admins see the plugins with `GET /api/admin/plugins` (id, name, version, source BUILTIN or JAR, file types, enabled, load
error) and switch one with `PUT /api/admin/plugins/{id}/enabled` and the body `{"enabled":false}`. This takes effect at once,
without a restart, and is written to the audit log. A jar that failed to load is listed as `jar:<file name>` with its error and
cannot be switched. At least one parser always stays enabled. There is no upload endpoint: jars are copied into the plugin
folder by hand and read at startup.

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

Put every other library your plugin needs inside the jar, for example with the Maven Shade plugin.
The application does not share its own libraries with plugins, so a plugin that uses a CSV or Excel
library must ship that library. Do not bundle the plugin-api classes, the application supplies them
(a bundled copy is ignored).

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
import java.util.Locale;

public class ExampleBankPlugin implements FileTypePlugin {
    public String id() { return "example-bank"; }
    public String name() { return "Example Bank statement"; }
    public String version() { return "1.0.0"; }

    public boolean supports(FileSample sample) {
        return sample.filename().toLowerCase(Locale.ROOT).endsWith(".exb");
    }

    public List<String> fileTypes() { return List.of(".exb"); }

    public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
        String currency = ctx.options().getOrDefault("currency", "USD");
        List<PaymentRecord> payments = new ArrayList<>();
        int line = 0;
        // The caller owns and closes the stream. Do not close it here.
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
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
- `id()` must be unique across all plugins, built-in ones (`nacha`, `tabular`) included, and must not
  start with `jar:`. A second plugin with the same id is reported as failed and not used.
- `supports` should look only at the file name and the first bytes. If it throws or takes more than a
  few seconds, the plugin is skipped for that file. Several plugins can support the same file. Jar
  plugins are asked first, in id order, then the built-in plugins, so a bank specific CSV plugin
  runs before the generic tabular importer.
- `fileTypes()` is optional. It lists the file name endings the plugin reads, for the future admin list.
- The caller owns and closes the `InputStream` given to `parse`. Do not close it.
- Fill `returnEntry` for returned or reversed items so the import pipeline can handle them.
- A bad jar, a missing service file or a constructor that throws never stops the application.

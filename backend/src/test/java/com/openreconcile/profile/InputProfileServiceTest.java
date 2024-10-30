package com.openreconcile.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.AbstractPostgresTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class InputProfileServiceTest extends AbstractPostgresTest {
    @Autowired InputProfileService service;

    @Test
    void create_find_and_list_round_trip_the_column_map() {
        var map = Map.of(CanonicalField.AMOUNT, "Amount", CanonicalField.UTR, "UTR No");
        InputProfile saved = service.create(new InputProfile("round-trip", ProfileKind.BANK_STATEMENT,
                ProfileFormat.CSV, ";", true, "dd/MM/yyyy", map));

        InputProfile found = service.findById(saved.getId()).orElseThrow();
        assertThat(found.getName()).isEqualTo("round-trip");
        assertThat(found.getKind()).isEqualTo(ProfileKind.BANK_STATEMENT);
        assertThat(found.getFormat()).isEqualTo(ProfileFormat.CSV);
        assertThat(found.getDelimiter()).isEqualTo(";");
        assertThat(found.isHasHeader()).isTrue();
        assertThat(found.getDateFormat()).isEqualTo("dd/MM/yyyy");
        assertThat(found.getColumnMap()).isEqualTo(map);
        assertThat(service.list()).extracting(InputProfile::getName).contains("round-trip");
    }
}

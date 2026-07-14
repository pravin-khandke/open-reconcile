package com.openreconcile.audit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Small fluent builder for audit snapshots used by the deterministic rule tests. */
public final class TestSnapshots {
    private TestSnapshots() {}

    public static Builder match() {
        return new Builder();
    }
}

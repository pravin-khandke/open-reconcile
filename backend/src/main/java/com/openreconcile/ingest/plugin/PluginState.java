package com.openreconcile.ingest.plugin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Whether an admin enabled or disabled a plugin. No row means enabled. */
@Entity
@Table(name = "plugin_state")
public class PluginState {
    @Id
    @Column(name = "plugin_id", length = 128)
    private String pluginId;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected PluginState() {}

    public PluginState(String pluginId, boolean enabled) {
        this.pluginId = pluginId;
        this.enabled = enabled;
    }

    public String getPluginId() { return pluginId; }
    public boolean isEnabled() { return enabled; }
}

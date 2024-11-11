package com.openreconcile.ingest.plugin;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PluginStateRepository extends JpaRepository<PluginState, String> {}

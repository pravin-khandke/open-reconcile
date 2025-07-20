package com.openreconcile.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.openreconcile.ingest.RequireAjaxHeader;
import com.openreconcile.ingest.plugin.ParserRegistry;
import com.openreconcile.ingest.plugin.PluginInfo;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * File type plugins: list and enable or disable. Jars are placed in the plugin folder by hand (there is no upload
 * endpoint on purpose). A disabled plugin is skipped at once, no restart needed.
 */
@RestController
@RequestMapping("/api/admin/plugins")
public class PluginAdminController {
    public record PluginView(String id, String name, String version, String source, List<String> fileTypes, boolean enabled,
                             String loadError, boolean toggleable) {}

    public record EnabledRequest(Boolean enabled) {}

    private final ParserRegistry registry;
    private final AuditService audit;

    public PluginAdminController(ParserRegistry registry, AuditService audit) {
        this.registry = registry;
        this.audit = audit;
    }

    @GetMapping
    public List<PluginView> list() {
        return registry.list().stream().sorted(Comparator.comparing(PluginInfo::id)).map(PluginAdminController::view).toList();
    }

    @PutMapping(value = "/{id:.+}/enabled", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public PluginView setEnabled(@PathVariable String id, @RequestBody JsonNode node, Authentication auth) {
        EnabledRequest b = StrictJson.read(node, EnabledRequest.class);
        if (b.enabled() == null) throw AdminException.invalid(Map.of("enabled", "enabled is required (true or false)"));
        return toggle(id, b.enabled(), auth.getName());
    }

    private synchronized PluginView toggle(String id, boolean enabled, String actor) {
        List<PluginInfo> all = registry.list();
        PluginInfo target = all.stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> AdminException.notFound("plugin"));
        if (target.loadError() != null) {
            throw AdminException.conflict("LOAD_FAILED", "this jar failed to load, so it cannot be enabled or disabled. Fix or remove the jar");
        }
        if (!enabled && target.enabled()) {
            long others = all.stream().filter(p -> p.loadError() == null && p.enabled() && !p.id().equals(id)).count();
            if (others == 0) throw AdminException.conflict("LAST_PARSER", "at least one parser must stay enabled");
        }
        boolean before = target.enabled();
        registry.setEnabled(id, enabled);
        if (before != enabled) {
            audit.record(actor, enabled ? "PLUGIN_ENABLED" : "PLUGIN_DISABLED", "plugin", abbreviate(id),
                    AuditDetails.of().put("pluginId", id).change("enabled", before, enabled).json());
        }
        return registry.list().stream().filter(p -> p.id().equals(id)).findFirst().map(PluginAdminController::view).orElseThrow();
    }

    private static String abbreviate(String id) {
        return id.length() <= 64 ? id : id.substring(0, 64);
    }

    private static PluginView view(PluginInfo p) {
        return new PluginView(p.id(), p.name(), p.version(), p.builtin() ? "BUILTIN" : "JAR", p.fileTypes(), p.enabled(),
                p.loadError(), p.loadError() == null);
    }
}

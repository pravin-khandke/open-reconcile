package com.openreconcile.profile;

import com.openreconcile.admin.AdminException;
import com.openreconcile.admin.AuditDetails;
import com.openreconcile.admin.AuditService;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin changes to input and output profiles: validation on save, optimistic version check, delete guards and audit.
 * Deleting an input profile is refused (409) while an import file refers to it or an inbound subfolder carries its name.
 * Deleting an output profile is refused while an export batch used it, and for the last remaining output profile
 * (there is no separate "default" setting, so the last one is the default).
 */
@Service
public class ProfileAdminService {
    public static final int SCHEMA_VERSION = 1;
    public static final String INPUT_TYPE = "INPUT_PROFILE";
    public static final String OUTPUT_TYPE = "OUTPUT_PROFILE";

    private final InputProfileRepository inputs;
    private final OutputProfileRepository outputs;
    private final OutputProfileService outputService;
    private final AuditService audit;
    private final SettingsService settings;
    private final JdbcTemplate jdbc;

    public ProfileAdminService(InputProfileRepository inputs, OutputProfileRepository outputs, OutputProfileService outputService,
                               AuditService audit, SettingsService settings, JdbcTemplate jdbc) {
        this.inputs = inputs;
        this.outputs = outputs;
        this.outputService = outputService;
        this.audit = audit;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    // ---------- input profiles ----------

    @Transactional(readOnly = true)
    public List<ProfileViews.Input> listInputs() {
        return inputs.findAll().stream().sorted(Comparator.comparing(p -> p.getName().toLowerCase())).map(ProfileViews.Input::of).toList();
    }

    @Transactional(readOnly = true)
    public ProfileViews.Input getInput(long id) {
        return ProfileViews.Input.of(inputs.findById(id).orElseThrow(() -> AdminException.notFound("input profile")));
    }

    @Transactional
    public ProfileViews.Input createInput(InputProfileSpec spec, String actor, boolean renameOnCollision) {
        Map<String, String> errors = spec.validate();
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        String name = spec.name().strip();
        if (inputs.existsByNameIgnoreCase(name)) {
            if (!renameOnCollision) throw nameTaken();
            name = freeName(name, n -> inputs.existsByNameIgnoreCase(n));
            spec = new InputProfileSpec(name, spec.kind(), spec.format(), spec.delimiter(), spec.hasHeader(), spec.dateFormat(), spec.columnMap());
            errors = spec.validate();
            if (!errors.isEmpty()) throw AdminException.invalid(errors);
        }
        InputProfile saved;
        try {
            saved = inputs.saveAndFlush(spec.toEntity());
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
        audit.record(actor, "INPUT_PROFILE_CREATED", "input_profile", String.valueOf(saved.getId()),
                AuditDetails.of().put("name", saved.getName()).put("kind", saved.getKind().name()).put("format", saved.getFormat().name()).json());
        return ProfileViews.Input.of(saved);
    }

    @Transactional
    public ProfileViews.Input updateInput(long id, Long version, InputProfileSpec spec, String actor) {
        if (version == null) throw AdminException.invalid(Map.of("version", "version is required (the version you read)"));
        InputProfile p = inputs.findById(id).orElseThrow(() -> AdminException.notFound("input profile"));
        if (!version.equals(p.getVersion())) throw versionConflict();
        Map<String, String> errors = spec.validate();
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        String newName = spec.name().strip();
        if (inputs.existsByNameIgnoreCaseAndIdNot(newName, id)) throw nameTaken();
        if (!newName.equals(p.getName()) && inboundFolderExists(p.getName())) {
            throw AdminException.conflict("IN_USE", "an inbound subfolder is named like this profile, so it cannot be renamed. Rename or remove the folder first");
        }
        InputProfileSpec before = InputProfileSpec.of(p);
        spec.applyTo(p);
        InputProfileSpec after = InputProfileSpec.of(p);
        AuditDetails d = AuditDetails.of().put("name", before.name())
                .change("name", before.name(), after.name()).change("kind", before.kind(), after.kind())
                .change("format", before.format(), after.format()).change("delimiter", before.delimiter(), after.delimiter())
                .change("hasHeader", before.hasHeader(), after.hasHeader()).change("dateFormat", before.dateFormat(), after.dateFormat())
                .change("columnMap", before.columnMap(), after.columnMap());
        InputProfile saved;
        try {
            saved = inputs.saveAndFlush(p);
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
        if (d.hasChanges()) audit.record(actor, "INPUT_PROFILE_UPDATED", "input_profile", String.valueOf(id), d.json());
        return ProfileViews.Input.of(saved);
    }

    @Transactional
    public void deleteInput(long id, String actor) {
        InputProfile p = inputs.findById(id).orElseThrow(() -> AdminException.notFound("input profile"));
        Integer used = jdbc.queryForObject("SELECT count(*) FROM import_file WHERE input_profile_id = ?", Integer.class, id);
        if (used != null && used > 0) {
            throw AdminException.conflict("IN_USE", "this profile was used by " + used + " import file(s) and cannot be deleted. Rename it or keep it");
        }
        if (inboundFolderExists(p.getName())) {
            throw AdminException.conflict("IN_USE", "an inbound subfolder is named like this profile, so it is used by the folder watcher. Remove the folder first");
        }
        inputs.delete(p);
        inputs.flush();
        audit.record(actor, "INPUT_PROFILE_DELETED", "input_profile", String.valueOf(id), AuditDetails.of().put("name", p.getName()).json());
    }

    /** Folder names under INBOUND_PATH are matched to profile names ignoring case by the watcher. */
    private boolean inboundFolderExists(String profileName) {
        try {
            Path dir = Paths.get(settings.get(SettingKey.INBOUND_PATH));
            if (!Files.isDirectory(dir)) return false;
            try (Stream<Path> s = Files.list(dir)) {
                return s.anyMatch(f -> Files.isDirectory(f) && f.getFileName().toString().equalsIgnoreCase(profileName));
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    // ---------- output profiles ----------

    @Transactional(readOnly = true)
    public List<ProfileViews.Output> listOutputs() {
        return outputs.findAll().stream().sorted(Comparator.comparing(p -> p.getName().toLowerCase())).map(ProfileViews.Output::of).toList();
    }

    @Transactional(readOnly = true)
    public ProfileViews.Output getOutput(long id) {
        return ProfileViews.Output.of(outputs.findById(id).orElseThrow(() -> AdminException.notFound("output profile")));
    }

    @Transactional
    public ProfileViews.Output createOutput(OutputProfileSpec spec, String actor, boolean renameOnCollision) {
        Map<String, String> errors = spec.validate(outputService);
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        String name = spec.name().strip();
        if (outputs.existsByNameIgnoreCase(name)) {
            if (!renameOnCollision) throw nameTaken();
            name = freeName(name, n -> outputs.existsByNameIgnoreCase(n));
            spec = new OutputProfileSpec(name, spec.format(), spec.delimiter(), spec.header(), spec.dateFormat(), spec.encoding(),
                    spec.utf8Bom(), spec.decimalSeparator(), spec.columns());
            errors = spec.validate(outputService);
            if (!errors.isEmpty()) throw AdminException.invalid(errors);
        }
        OutputProfile saved;
        try {
            saved = outputService.create(spec.toEntity());
        } catch (IllegalArgumentException e) {
            throw nameTaken();
        }
        audit.record(actor, "OUTPUT_PROFILE_CREATED", "output_profile", String.valueOf(saved.getId()),
                AuditDetails.of().put("name", saved.getName()).put("format", saved.getFormat().name()).json());
        return ProfileViews.Output.of(saved);
    }

    @Transactional
    public ProfileViews.Output updateOutput(long id, Long version, OutputProfileSpec spec, String actor) {
        if (version == null) throw AdminException.invalid(Map.of("version", "version is required (the version you read)"));
        OutputProfile p = outputs.findById(id).orElseThrow(() -> AdminException.notFound("output profile"));
        if (!version.equals(p.getVersion())) throw versionConflict();
        Map<String, String> errors = spec.validate(outputService);
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        if (outputs.existsByNameIgnoreCaseAndIdNot(spec.name().strip(), id)) throw nameTaken();
        OutputProfileSpec before = OutputProfileSpec.of(p);
        spec.applyTo(p);
        OutputProfileSpec after = OutputProfileSpec.of(p);
        AuditDetails d = AuditDetails.of().put("name", before.name())
                .change("name", before.name(), after.name()).change("format", before.format(), after.format())
                .change("delimiter", before.delimiter(), after.delimiter()).change("header", before.header(), after.header())
                .change("dateFormat", before.dateFormat(), after.dateFormat()).change("encoding", before.encoding(), after.encoding())
                .change("utf8Bom", before.utf8Bom(), after.utf8Bom()).change("decimalSeparator", before.decimalSeparator(), after.decimalSeparator())
                .change("columns", before.columns(), after.columns());
        OutputProfile saved = outputService.update(p);
        if (d.hasChanges()) audit.record(actor, "OUTPUT_PROFILE_UPDATED", "output_profile", String.valueOf(id), d.json());
        return ProfileViews.Output.of(saved);
    }

    @Transactional
    public void deleteOutput(long id, String actor) {
        // lock all rows so two deletes cannot both see "another profile remains"
        List<Long> ids = jdbc.queryForList("SELECT id FROM output_profile ORDER BY id FOR UPDATE", Long.class);
        OutputProfile p = outputs.findById(id).orElseThrow(() -> AdminException.notFound("output profile"));
        if (ids.size() <= 1) throw AdminException.conflict("LAST_PROFILE", "the last output profile (the default) cannot be deleted");
        Integer used = jdbc.queryForObject("SELECT count(*) FROM export_batch WHERE profile_id = ?", Integer.class, id);
        if (used != null && used > 0) {
            throw AdminException.conflict("IN_USE", "this profile was used by " + used + " export batch(es) and cannot be deleted");
        }
        outputs.delete(p);
        outputs.flush();
        audit.record(actor, "OUTPUT_PROFILE_DELETED", "output_profile", String.valueOf(id), AuditDetails.of().put("name", p.getName()).json());
    }

    // ---------- helpers ----------

    private static String freeName(String base, java.util.function.Predicate<String> taken) {
        for (int i = 2; i < 1000; i++) {
            String candidate = base + " (" + i + ")";
            if (!taken.test(candidate)) return candidate;
        }
        throw nameTaken();
    }

    private static AdminException nameTaken() {
        return AdminException.conflict("NAME_TAKEN", "a profile with that name already exists (names ignore case)");
    }

    private static AdminException versionConflict() {
        return AdminException.conflict("VERSION_CONFLICT", "the profile was changed by someone else, reload it and apply your change again");
    }
}

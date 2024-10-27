package com.openreconcile.admin;

import com.openreconcile.domain.AuditLog;
import com.openreconcile.domain.AuditLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {
    private final AuditLogRepository repo;

    public AuditService(AuditLogRepository repo) {
        this.repo = repo;
    }

    /** Writes one audit row stamped with the current time. Never pass secrets in detail. */
    @Transactional
    public AuditLog record(String userName, String action, String entity, String entityId, String detail) {
        return repo.save(new AuditLog(userName, action, entity, entityId, detail));
    }
}

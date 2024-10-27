package com.openreconcile.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "audit_log")
public class AuditLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_name", nullable = false)
    private String userName;

    @Column(nullable = false, length = 64)
    private String action;

    @Column(nullable = false, length = 64)
    private String entity;

    @Column(name = "entity_id", length = 64)
    private String entityId;

    @Column(name = "at", nullable = false)
    private Instant at = Instant.now();

    @Column(columnDefinition = "text")
    private String detail;

    protected AuditLog() {}

    public AuditLog(String userName, String action, String entity, String entityId, String detail) {
        this.userName = userName;
        this.action = action;
        this.entity = entity;
        this.entityId = entityId;
        this.detail = detail;
    }

    public Long getId() { return id; }
    public String getUserName() { return userName; }
    public String getAction() { return action; }
    public String getEntity() { return entity; }
    public String getEntityId() { return entityId; }
    public Instant getAt() { return at; }
    public String getDetail() { return detail; }
}

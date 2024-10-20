package com.openreconcile.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "customer")
public class Customer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "external_ref", nullable = false, unique = true)
    private String externalRef;

    @Column(nullable = false)
    private String name;

    protected Customer() {}

    public Customer(String externalRef, String name) {
        this.externalRef = externalRef;
        this.name = name;
    }

    public Long getId() { return id; }
    public String getExternalRef() { return externalRef; }
    public void setExternalRef(String externalRef) { this.externalRef = externalRef; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

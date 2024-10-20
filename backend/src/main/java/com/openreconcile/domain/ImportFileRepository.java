package com.openreconcile.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportFileRepository extends JpaRepository<ImportFile, Long> {
    boolean existsBySha256(String sha256);
}

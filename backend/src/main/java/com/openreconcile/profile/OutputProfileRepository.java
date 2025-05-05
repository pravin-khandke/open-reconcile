package com.openreconcile.profile;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OutputProfileRepository extends JpaRepository<OutputProfile, Long> {
    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);
}

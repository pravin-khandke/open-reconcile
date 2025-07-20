package com.openreconcile.profile;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InputProfileRepository extends JpaRepository<InputProfile, Long> {
    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);
}

package com.openreconcile.profile;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InputProfileService {
    private final InputProfileRepository repository;

    public InputProfileService(InputProfileRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public InputProfile create(InputProfile profile) {
        return repository.save(profile);
    }

    @Transactional(readOnly = true)
    public Optional<InputProfile> findById(Long id) {
        return repository.findById(id);
    }

    @Transactional(readOnly = true)
    public List<InputProfile> list() {
        return repository.findAll();
    }
}

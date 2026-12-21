package com.amigoscode.protection.quotes.persistence;

import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.ApplicationRepository;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Repository;

/** Good enough until saved applications have to survive a restart. */
@Repository
class InMemoryApplicationRepository implements ApplicationRepository {

    private final Map<UUID, Application> applications = new ConcurrentHashMap<>();

    @Override
    public UUID save(Application application) {
        UUID id = UUID.randomUUID();
        applications.put(id, application);
        return id;
    }

    @Override
    public Optional<Application> findById(UUID id) {
        return Optional.ofNullable(applications.get(id));
    }
}

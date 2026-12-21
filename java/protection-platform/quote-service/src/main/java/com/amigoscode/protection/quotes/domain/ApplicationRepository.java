package com.amigoscode.protection.quotes.domain;

import java.util.Optional;
import java.util.UUID;

/** Port: where saved applications live. In memory for now. */
public interface ApplicationRepository {

    UUID save(Application application);

    Optional<Application> findById(UUID id);
}

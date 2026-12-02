package com.amigoscode.realdb.subscription;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The acceptance checks call subscribe by name: fix it, do not rename it. */
public interface SubscriberRepository extends Repository<Subscriber, Long> {

    /**
     * Adds the address unless it is already subscribed, in any capitalisation. One statement, so two
     * requests for the same address at the same moment cannot both insert it.
     *
     * @return 1 if the address was added, 0 if it was already there
     */
    @Modifying
    @Transactional
    @Query(value = """
            insert into subscriber (email) values (:email)
            on conflict (lower(email)) do nothing
            """, nativeQuery = true)
    int subscribe(@Param("email") String email);

    long count();
}

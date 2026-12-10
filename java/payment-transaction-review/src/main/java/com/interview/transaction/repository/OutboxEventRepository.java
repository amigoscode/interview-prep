package com.interview.transaction.repository;

import com.interview.transaction.messaging.OutboxEvent;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

  List<OutboxEvent> findByPublishedAtIsNullOrderByIdAsc(Limit limit);

  List<OutboxEvent> findByMessageKeyOrderByIdAsc(String messageKey);
}

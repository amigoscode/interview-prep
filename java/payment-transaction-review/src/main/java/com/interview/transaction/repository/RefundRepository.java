package com.interview.transaction.repository;

import com.interview.transaction.domain.Refund;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundRepository extends JpaRepository<Refund, Long> {

  Optional<Refund> findByMerchantIdAndIdempotencyKey(String merchantId, String idempotencyKey);
}

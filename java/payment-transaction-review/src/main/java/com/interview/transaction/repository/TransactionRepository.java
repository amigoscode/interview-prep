package com.interview.transaction.repository;

import com.interview.transaction.domain.Transaction;
import com.interview.transaction.domain.TransactionStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Every lookup a caller can reach takes the merchant, so one merchant can never see another's rows.
 * Filtering, sorting and the page cap happen in the database, on the (merchant_id, created_at, id) index.
 */
public interface TransactionRepository extends JpaRepository<Transaction, Long> {

  Optional<Transaction> findByIdAndMerchantId(Long id, String merchantId);

  Optional<Transaction> findByMerchantIdAndReference(String merchantId, String reference);

  List<Transaction> findByMerchantIdOrderByCreatedAtDescIdDesc(String merchantId, Limit limit);

  List<Transaction> findByMerchantIdAndStatusOrderByCreatedAtDescIdDesc(String merchantId,
      TransactionStatus status, Limit limit);

  /** A bound parameter: LIKE wildcards in the input are escaped by Spring Data, never concatenated. */
  List<Transaction> findByMerchantIdAndReferenceContainingOrderByCreatedAtDescIdDesc(String merchantId,
      String reference, Limit limit);
}

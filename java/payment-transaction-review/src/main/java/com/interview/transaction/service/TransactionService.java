package com.interview.transaction.service;

import com.interview.transaction.api.CreateTransactionRequest;
import com.interview.transaction.api.IdempotentResult;
import com.interview.transaction.api.RefundRequest;
import com.interview.transaction.api.RefundResponse;
import com.interview.transaction.api.TransactionResponse;
import com.interview.transaction.card.CardVault;
import com.interview.transaction.domain.Money;
import com.interview.transaction.domain.Refund;
import com.interview.transaction.domain.Transaction;
import com.interview.transaction.domain.TransactionNotFoundException;
import com.interview.transaction.domain.TransactionStatus;
import com.interview.transaction.messaging.EventType;
import com.interview.transaction.messaging.TransactionEventPublisher;
import com.interview.transaction.repository.RefundRepository;
import com.interview.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One public transactional method per use case. Every method takes the merchant from the caller's token
 * and looks the transaction up by id and merchant together, so another merchant's transaction is simply
 * not found. Entities stay in here; callers get response records.
 *
 * <p>Concurrent changes to one transaction are caught by its {@code @Version}: the second commit fails
 * with an optimistic locking exception and the caller gets 409. The event for each change is written to
 * the outbox in the same transaction.
 */
@Service
public class TransactionService {

  static final BigDecimal FEE_RATE = new BigDecimal("0.029");
  static final long FIXED_FEE_MINOR = 30;
  static final int MAX_PAGE_SIZE = 100;

  private final TransactionRepository transactionRepository;
  private final RefundRepository refundRepository;
  private final TransactionEventPublisher eventPublisher;
  private final CardVault cardVault;
  private final Clock clock;

  public TransactionService(TransactionRepository transactionRepository, RefundRepository refundRepository,
      TransactionEventPublisher eventPublisher, CardVault cardVault, Clock clock) {
    this.transactionRepository = transactionRepository;
    this.refundRepository = refundRepository;
    this.eventPublisher = eventPublisher;
    this.cardVault = cardVault;
    this.clock = clock;
  }

  /**
   * The merchant's reference is the idempotency key for creates, unique per merchant in the database. A
   * retry with the same reference and the same amount gets the first transaction back; a different
   * request under a used reference is a 409.
   */
  @Transactional
  public IdempotentResult<TransactionResponse> create(String merchantId, CreateTransactionRequest request) {
    Optional<Transaction> existing = transactionRepository.findByMerchantIdAndReference(merchantId, request.reference());
    if (existing.isPresent()) {
      Transaction first = existing.get();
      if (first.getAmount() != request.amount() || !first.getCurrency().equals(request.currency())) {
        throw new IdempotencyKeyReusedException("Reference " + request.reference() + " was used for another transaction");
      }
      return new IdempotentResult<>(TransactionResponse.from(first), true);
    }
    String currency = validCurrency(request.currency());
    CardVault.CardToken card = cardVault.tokenise(request.cardNumber(), request.cardHolder());
    Transaction transaction = Transaction.authorize(merchantId, request.reference(), request.amount(), currency,
        feeFor(request.amount()), card.token(), card.last4(), clock.instant());
    transactionRepository.save(transaction);
    eventPublisher.publish(EventType.TRANSACTION_AUTHORIZED, transaction, transaction.getAmount());
    return new IdempotentResult<>(TransactionResponse.from(transaction), false);
  }

  @Transactional(readOnly = true)
  public TransactionResponse get(String merchantId, long id) {
    return TransactionResponse.from(owned(merchantId, id));
  }

  @Transactional(readOnly = true)
  public List<TransactionResponse> findByMerchant(String merchantId, TransactionStatus status, int limit) {
    Limit page = Limit.of(Math.clamp(limit, 1, MAX_PAGE_SIZE));
    List<Transaction> found = status == null
        ? transactionRepository.findByMerchantIdOrderByCreatedAtDescIdDesc(merchantId, page)
        : transactionRepository.findByMerchantIdAndStatusOrderByCreatedAtDescIdDesc(merchantId, status, page);
    return found.stream().map(TransactionResponse::from).toList();
  }

  @Transactional(readOnly = true)
  public List<TransactionResponse> searchByReference(String merchantId, String reference) {
    return transactionRepository
        .findByMerchantIdAndReferenceContainingOrderByCreatedAtDescIdDesc(merchantId, reference, Limit.of(MAX_PAGE_SIZE))
        .stream().map(TransactionResponse::from).toList();
  }

  @Transactional
  public TransactionResponse capture(String merchantId, long id, Long amount) {
    Transaction transaction = owned(merchantId, id);
    transaction.capture(amount);
    eventPublisher.publish(EventType.TRANSACTION_CAPTURED, transaction, transaction.getCapturedAmount());
    return TransactionResponse.from(transaction);
  }

  /**
   * Owner check, then the idempotency key, then the rule in the entity, then the refund row and the
   * event, all in one transaction. Two refunds racing on one transaction: both pass the check in memory,
   * the version column lets only the first commit (the second gets 409 and can retry with its key).
   */
  @Transactional
  public IdempotentResult<RefundResponse> refund(String merchantId, long id, RefundRequest request,
      String idempotencyKey) {
    Transaction transaction = owned(merchantId, id);
    if (idempotencyKey != null) {
      Optional<Refund> earlier = refundRepository.findByMerchantIdAndIdempotencyKey(merchantId, idempotencyKey);
      if (earlier.isPresent()) {
        if (!earlier.get().sameRequestAs(id, request.amount())) {
          throw new IdempotencyKeyReusedException("Idempotency-Key " + idempotencyKey + " was used for another refund");
        }
        return new IdempotentResult<>(RefundResponse.from(earlier.get()), true);
      }
    }
    transaction.refund(request.amount());
    Refund refund = refundRepository.save(
        Refund.of(transaction, request.amount(), request.reason(), idempotencyKey, clock.instant()));
    eventPublisher.publish(EventType.REFUND_CREATED, transaction, refund.getAmount());
    return new IdempotentResult<>(RefundResponse.from(refund), false);
  }

  @Transactional
  public TransactionResponse voidTransaction(String merchantId, long id) {
    Transaction transaction = owned(merchantId, id);
    transaction.voidAuthorization();
    eventPublisher.publish(EventType.TRANSACTION_VOIDED, transaction, transaction.getAmount());
    return TransactionResponse.from(transaction);
  }

  private Transaction owned(String merchantId, long id) {
    return transactionRepository.findByIdAndMerchantId(id, merchantId)
        .orElseThrow(() -> new TransactionNotFoundException(id));
  }

  private static String validCurrency(String code) {
    try {
      return Money.currency(code).getCurrencyCode();
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("Unknown currency " + code);
    }
  }

  /** 2.9% plus a fixed 30 minor units, rounded half-even. A real system reads this per merchant. */
  static long feeFor(long amount) {
    return BigDecimal.valueOf(amount).multiply(FEE_RATE).setScale(0, RoundingMode.HALF_EVEN).longValueExact()
        + FIXED_FEE_MINOR;
  }
}

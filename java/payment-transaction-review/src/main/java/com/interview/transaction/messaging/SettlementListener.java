package com.interview.transaction.messaging;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.interview.transaction.domain.Money;
import com.interview.transaction.domain.Transaction;
import com.interview.transaction.domain.TransactionNotFoundException;
import com.interview.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The acquirer sends one message per settled transaction, amount in decimals of the currency:
 * {"transactionId": 1, "amount": 49.99}
 *
 * <p>Kafka delivers at least once, so the same message can arrive twice: settling sets the amount
 * instead of adding to it, and a repeat is a no-op. Failures are thrown, not swallowed: the container's
 * error handler (see {@code KafkaConfig}) retries a few times (the transaction may not be committed
 * yet) and then moves the message to {@code settlements.DLT}. A message that can never succeed goes
 * there at once.
 */
@Component
public class SettlementListener {

  private static final Logger log = LoggerFactory.getLogger(SettlementListener.class);

  private final TransactionRepository transactionRepository;
  private final ObjectReader reader;

  public SettlementListener(TransactionRepository transactionRepository, ObjectMapper objectMapper) {
    this.transactionRepository = transactionRepository;
    this.reader = objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
  }

  @Transactional
  @KafkaListener(topics = "settlements", groupId = "transaction-service")
  public void onSettlement(String message) {
    Settlement settlement = parse(message);
    Transaction transaction = transactionRepository.findById(settlement.transactionId())
        .orElseThrow(() -> new TransactionNotFoundException(settlement.transactionId()));
    long amount = Money.toMinorUnits(settlement.amount(), transaction.getCurrency());
    if (transaction.settle(amount)) {
      log.info("Transaction {} settled for {} {}", transaction.getId(), amount, transaction.getCurrency());
    } else {
      log.info("Duplicate settlement for transaction {} ignored", transaction.getId());
    }
  }

  private Settlement parse(String message) {
    try {
      JsonNode node = reader.readTree(message);
      JsonNode id = node.get("transactionId");
      JsonNode amount = node.get("amount");
      if (id == null || !id.canConvertToExactIntegral() || amount == null || !amount.isNumber()) {
        throw new IllegalArgumentException("transactionId and amount are required numbers");
      }
      return new Settlement(id.longValue(), amount.decimalValue());
    } catch (Exception e) {
      throw new SettlementRejectedException("Unreadable settlement message", e);
    }
  }

  private record Settlement(long transactionId, BigDecimal amount) {
  }
}

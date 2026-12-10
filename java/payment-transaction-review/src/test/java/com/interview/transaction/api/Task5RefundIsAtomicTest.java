package com.interview.transaction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.interview.transaction.ApiTestSupport;
import com.interview.transaction.messaging.EventType;
import com.interview.transaction.messaging.OutboxEvent;
import com.interview.transaction.messaging.TransactionEventPublisher;
import com.interview.transaction.repository.OutboxEventRepository;
import com.interview.transaction.repository.RefundRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** Task 5 (and 6): the refund row, the new refunded total and the event commit together or not at all. */
class Task5RefundIsAtomicTest extends ApiTestSupport {

  @MockitoSpyBean
  TransactionEventPublisher eventPublisher;

  @Autowired
  RefundRepository refundRepository;

  @Autowired
  TransactionTemplate transactionTemplate;

  @Autowired
  OutboxEventRepository outbox;

  @Test
  void whenTheEventCannotBeWrittenTheRefundIsRolledBack() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    // stubbing calls the spy, and publish() demands a transaction
    transactionTemplate.executeWithoutResult(s -> doThrow(new IllegalStateException("outbox down"))
        .when(eventPublisher).publish(eq(EventType.REFUND_CREATED), any(), anyLong()));

    refund(MERCHANT_A, id, 1_000, null).andExpect(status().isInternalServerError());

    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isZero();
    assertThat(refundRepository.findAll().stream().filter(r -> r.getTransactionId() == id)).isEmpty();
  }

  @Test
  void whenTheRefundFailsAfterTheEventIsWrittenTheEventIsRolledBackToo() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    transactionTemplate.executeWithoutResult(s -> doAnswer(invocation -> {
      invocation.callRealMethod();
      throw new IllegalStateException("fails after the event was written");
    }).when(eventPublisher).publish(eq(EventType.REFUND_CREATED), any(), anyLong()));

    refund(MERCHANT_A, id, 1_000, null).andExpect(status().isInternalServerError());

    assertThat(outbox.findByMessageKeyOrderByIdAsc(String.valueOf(id))).extracting(OutboxEvent::getEventType)
        .containsExactly("TRANSACTION_AUTHORIZED", "TRANSACTION_CAPTURED");
    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isZero();
  }
}

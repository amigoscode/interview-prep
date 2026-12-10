package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.DiscountPolicy;
import com.foodtakeway.order.domain.Order;
import com.foodtakeway.order.domain.OrderNotFoundException;
import com.foodtakeway.order.domain.OrderStatus;
import com.foodtakeway.order.domain.ThresholdDiscountPolicy;
import com.foodtakeway.order.persistence.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Task 9: unit tests for placing and processing orders. Repository, events and the slow
 * fulfilment step are mocks, so nothing sleeps for 10 seconds.
 */
@ExtendWith(MockitoExtension.class)
class Task9OrderServiceTest {

    @Mock
    OrderRepository repository;
    @Mock
    OrderEventPublisher eventPublisher;
    @Mock
    OrderFulfilment fulfilment;

    @Nested
    class PlaceOrder {

        DefaultOrderService service;

        @BeforeEach
        void setUp() {
            service = new DefaultOrderService(repository, eventPublisher);
            lenient().when(repository.save(any(Order.class))).thenAnswer(call -> call.getArgument(0));
        }

        @Test
        void savesAPlacedOrderAndReturnsIt() {
            Order order = service.placeOrder(new BigDecimal("150"), "a@example.com");

            ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
            verify(repository).save(saved.capture());
            assertThat(saved.getValue()).isSameAs(order);
            assertThat(order.getOrderId()).startsWith("ORD-");
            assertThat(order.getUserEmail()).isEqualTo("a@example.com");
            assertThat(order.getStatus()).isEqualTo(OrderStatus.PLACED);
        }

        @Test
        void doesNotDiscountOrProcessWhilePlacing() {
            Order order = service.placeOrder(new BigDecimal("150"), "a@example.com");

            assertThat(order.getAmount()).isEqualByComparingTo("150");
            assertThat(order.isProcessed()).isFalse();
            verifyNoInteractions(fulfilment);
        }

        @Test
        void publishesOrderPlacedAfterSaving() {
            Order order = service.placeOrder(new BigDecimal("20"), "a@example.com");

            InOrder inOrder = inOrder(repository, eventPublisher);
            inOrder.verify(repository).save(order);
            inOrder.verify(eventPublisher).orderPlaced(order);
            verify(eventPublisher, never()).orderProcessed(any());
        }

        @Test
        void twoOrdersGetDifferentIds() {
            Order first = service.placeOrder(BigDecimal.ONE, "a@example.com");
            Order second = service.placeOrder(BigDecimal.ONE, "a@example.com");
            assertThat(first.getOrderId()).isNotEqualTo(second.getOrderId());
        }

        @Test
        void getOrderThrowsForUnknownId() {
            when(repository.findById("nope")).thenReturn(Optional.empty());
            assertThatThrownBy(() -> service.getOrder("nope")).isInstanceOf(OrderNotFoundException.class);
        }
    }

    @Nested
    class ProcessOrder {

        final DiscountPolicy discountPolicy = new ThresholdDiscountPolicy(new BigDecimal("100"), new BigDecimal("10"));
        OrderProcessor processor;

        @BeforeEach
        void setUp() {
            processor = new OrderProcessor(repository, discountPolicy, fulfilment, eventPublisher);
        }

        private Order stored(String amount) {
            Order order = Order.place("a@example.com", new BigDecimal(amount));
            when(repository.findById(order.getOrderId())).thenReturn(Optional.of(order));
            return order;
        }

        @Test
        void appliesDiscountAbove100() {
            Order order = stored("150");
            when(repository.save(order)).thenReturn(order);

            processor.process(order.getOrderId());

            assertThat(order.getAmount()).isEqualByComparingTo("135");
        }

        @Test
        void noDiscountAt100OrBelow() {
            Order hundred = stored("100");
            Order forty = stored("40");
            when(repository.save(any(Order.class))).thenAnswer(call -> call.getArgument(0));

            processor.process(hundred.getOrderId());
            processor.process(forty.getOrderId());

            assertThat(hundred.getAmount()).isEqualByComparingTo("100");
            assertThat(forty.getAmount()).isEqualByComparingTo("40");
        }

        @Test
        void discountsThenFulfilsThenSavesAsProcessedThenPublishes() {
            Order order = stored("150");
            when(repository.save(order)).thenReturn(order);

            processor.process(order.getOrderId());

            InOrder inOrder = inOrder(fulfilment, repository, eventPublisher);
            inOrder.verify(fulfilment).fulfil(order);
            inOrder.verify(repository).save(order);
            inOrder.verify(eventPublisher).orderProcessed(order);
            assertThat(order.isProcessed()).isTrue();
        }

        @Test
        void fulfilmentSeesTheDiscountedAmount() {
            Order order = stored("200");
            when(repository.save(order)).thenReturn(order);
            BigDecimal[] seen = new BigDecimal[1];
            org.mockito.Mockito.doAnswer(call -> seen[0] = call.<Order>getArgument(0).getAmount())
                    .when(fulfilment).fulfil(order);

            processor.process(order.getOrderId());

            assertThat(seen[0]).isEqualByComparingTo("180");
        }

        @Test
        void alreadyProcessedOrderIsSkipped() {
            Order order = stored("150");
            when(repository.save(order)).thenReturn(order);
            processor.process(order.getOrderId());

            processor.process(order.getOrderId()); // the same event delivered twice

            assertThat(order.getAmount()).isEqualByComparingTo("135");
            verify(fulfilment).fulfil(order);
            verify(repository).save(order);
            verify(eventPublisher).orderProcessed(order);
        }

        @Test
        void unknownOrderThrowsAndNothingHappens() {
            when(repository.findById("ORD-missing")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> processor.process("ORD-missing")).isInstanceOf(OrderNotFoundException.class);
            verifyNoInteractions(fulfilment, eventPublisher);
        }

        @Test
        void failedFulfilmentLeavesTheOrderUnprocessedSoARetryCanFinishIt() {
            Order order = stored("50");
            org.mockito.Mockito.doThrow(new IllegalStateException("invoice service down")).when(fulfilment).fulfil(order);

            assertThatThrownBy(() -> processor.process(order.getOrderId())).isInstanceOf(IllegalStateException.class);
            verify(repository, never()).save(any());
            verify(eventPublisher, never()).orderProcessed(any());
        }
    }
}

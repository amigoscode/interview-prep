package com.amigoscode.pool.web;

import com.amigoscode.pool.cart.CartNotFoundException;
import com.amigoscode.pool.checkout.OutOfStockException;
import com.amigoscode.pool.checkout.PaymentPendingException;
import com.amigoscode.pool.provider.ProviderException;
import com.amigoscode.pool.report.ReportRejectedException;
import java.sql.SQLTransientConnectionException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns failures into clear JSON errors. Nothing to change here. */
@RestControllerAdvice
public class ApiExceptionHandler {

    public record ApiError(String code, String message) {
    }

    public record Pending(String code, long orderId, String message) {
    }

    @ExceptionHandler(CartNotFoundException.class)
    public ResponseEntity<ApiError> cartNotFound(CartNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, "CART_NOT_FOUND", e.getMessage());
    }

    @ExceptionHandler(OutOfStockException.class)
    public ResponseEntity<ApiError> outOfStock(OutOfStockException e) {
        return error(HttpStatus.CONFLICT, "OUT_OF_STOCK", e.getMessage());
    }

    /** 202 Accepted: the order exists, the payment is not confirmed yet. Not a failure: the money may have moved. */
    @ExceptionHandler(PaymentPendingException.class)
    public ResponseEntity<Pending> paymentPending(PaymentPendingException e) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new Pending("PAYMENT_PENDING", e.orderId(), e.getMessage()));
    }

    @ExceptionHandler(ProviderException.class)
    public ResponseEntity<ApiError> provider(ProviderException e) {
        return error(HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR", e.getMessage());
    }

    @ExceptionHandler(ReportRejectedException.class)
    public ResponseEntity<ApiError> reportRejected(ReportRejectedException e) {
        return error(HttpStatus.BAD_REQUEST, "REPORT_REJECTED", e.getMessage());
    }

    /**
     * No connection became free within spring.datasource.hikari.connection-timeout. HikariCP throws
     * SQLTransientConnectionException; Spring wraps it in CannotCreateTransactionException when a
     * transaction starts, or in a DataAccessException for a plain query.
     */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessException.class})
    public ResponseEntity<ApiError> database(RuntimeException e) {
        Throwable cause = e;
        while (cause != null && !(cause instanceof SQLTransientConnectionException)) {
            cause = cause.getCause();
        }
        if (cause == null) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "DATABASE_ERROR", e.getMessage());
        }
        String message = cause.getMessage();
        if (cause.getCause() != null && cause.getCause().getMessage() != null) {
            // For example Postgres refusing a new connection: "FATAL: sorry, too many clients already".
            message += " Caused by: " + cause.getCause().getMessage().lines().findFirst().orElse("");
        }
        return error(HttpStatus.SERVICE_UNAVAILABLE, "DB_POOL_TIMEOUT", message);
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, message));
    }
}

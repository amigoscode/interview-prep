package com.amigoscode.virtualthreads;

import com.amigoscode.virtualthreads.airline.AirlineBusyException;
import com.amigoscode.virtualthreads.airline.AirlineUnavailableException;
import com.amigoscode.virtualthreads.fares.UnknownRouteException;
import com.amigoscode.virtualthreads.money.UnknownCurrencyException;
import java.sql.SQLTransientConnectionException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns the failures a fare search can run into into clear JSON errors. Nothing to change here. */
@RestControllerAdvice
public class ApiExceptionHandler {

    public record ApiError(String code, String message) {
    }

    @ExceptionHandler(UnknownRouteException.class)
    public ResponseEntity<ApiError> unknownRoute(UnknownRouteException e) {
        return error(HttpStatus.NOT_FOUND, "UNKNOWN_ROUTE", e.getMessage());
    }

    @ExceptionHandler(UnknownCurrencyException.class)
    public ResponseEntity<ApiError> unknownCurrency(UnknownCurrencyException e) {
        return error(HttpStatus.BAD_REQUEST, "UNKNOWN_CURRENCY", e.getMessage());
    }

    /** The airline refused the call: too many calls were in progress at once. */
    @ExceptionHandler(AirlineBusyException.class)
    public ResponseEntity<ApiError> airlineBusy(AirlineBusyException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "AIRLINE_BUSY", e.getMessage());
    }

    @ExceptionHandler(AirlineUnavailableException.class)
    public ResponseEntity<ApiError> airlineUnavailable(AirlineUnavailableException e) {
        return error(HttpStatus.BAD_GATEWAY, "AIRLINE_ERROR", e.getMessage());
    }

    /**
     * No database connection became free within spring.datasource.hikari.connection-timeout.
     * Spring wraps HikariCP's SQLTransientConnectionException: in CannotCreateTransactionException
     * when a @Transactional method starts, in CannotGetJdbcConnectionException for a plain query.
     */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    public ResponseEntity<ApiError> noConnection(RuntimeException e) {
        Throwable cause = e;
        while (cause != null && !(cause instanceof SQLTransientConnectionException)) {
            cause = cause.getCause();
        }
        if (cause == null) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_ERROR", e.getMessage());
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

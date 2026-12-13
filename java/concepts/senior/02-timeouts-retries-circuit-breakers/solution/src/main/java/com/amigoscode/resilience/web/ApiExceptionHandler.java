package com.amigoscode.resilience.web;

import com.amigoscode.resilience.checkout.PaymentDeclinedException;
import com.amigoscode.resilience.checkout.PaymentNotConfirmedException;
import com.amigoscode.resilience.pricing.UnknownProductException;
import com.amigoscode.resilience.provider.CircuitOpenException;
import com.amigoscode.resilience.provider.ProviderRejectedException;
import com.amigoscode.resilience.provider.ProviderTimeoutException;
import com.amigoscode.resilience.provider.ProviderUnavailableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.resilience.InvocationRejectedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Says to our caller what went wrong with the provider, on purpose, instead of a 500:
 *
 * <pre>
 *   504 Gateway Timeout       the provider did not answer in time
 *   503 Service Unavailable   the provider is failing, the circuit is open, or too many calls are waiting
 *   502 Bad Gateway           the provider rejected a request we built (our bug, not the caller's)
 * </pre>
 *
 * Every body is a ProblemDetail with a "code" the caller can switch on.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ProviderTimeoutException.class)
    ProblemDetail timeout(ProviderTimeoutException e) {
        return problem(HttpStatus.GATEWAY_TIMEOUT, "PROVIDER_TIMEOUT", e.getMessage());
    }

    @ExceptionHandler(ProviderUnavailableException.class)
    ProblemDetail unavailable(ProviderUnavailableException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_UNAVAILABLE", e.getMessage());
    }

    @ExceptionHandler(CircuitOpenException.class)
    ProblemDetail circuitOpen(CircuitOpenException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "CIRCUIT_OPEN", e.getMessage());
    }

    @ExceptionHandler(InvocationRejectedException.class)
    ProblemDetail busy(InvocationRejectedException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_BUSY",
                "Too many calls are already waiting for the provider: " + e.getMessage());
    }

    @ExceptionHandler(UnknownProductException.class)
    ProblemDetail unknownProduct(UnknownProductException e) {
        return problem(HttpStatus.NOT_FOUND, "UNKNOWN_PRODUCT", e.getMessage());
    }

    @ExceptionHandler(PaymentDeclinedException.class)
    ProblemDetail declined(PaymentDeclinedException e) {
        return problem(HttpStatus.PAYMENT_REQUIRED, "PAYMENT_DECLINED", e.getMessage());
    }

    @ExceptionHandler(ProviderRejectedException.class)
    ProblemDetail rejected(ProviderRejectedException e) {
        return problem(HttpStatus.BAD_GATEWAY, "PROVIDER_REJECTED", e.getMessage());
    }

    @ExceptionHandler(PaymentNotConfirmedException.class)
    ProblemDetail notConfirmed(PaymentNotConfirmedException e) {
        ProblemDetail problem = problem(HttpStatus.SERVICE_UNAVAILABLE, "PAYMENT_NOT_CONFIRMED", e.getMessage());
        problem.setProperty("idempotencyKey", e.idempotencyKey());
        return problem;
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}

package com.amigoscode.observability.orders;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class OrderExceptionHandler {

    @ExceptionHandler(OrderFailedException.class)
    ProblemDetail orderFailed(OrderFailedException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
        problem.setTitle("Order failed");
        problem.setProperty("orderId", e.orderId());
        problem.setProperty("reason", e.reason().tag());
        return problem;
    }
}

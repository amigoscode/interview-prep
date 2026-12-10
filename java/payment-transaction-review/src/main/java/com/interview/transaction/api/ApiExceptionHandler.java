package com.interview.transaction.api;

import com.interview.transaction.domain.InvalidAmountException;
import com.interview.transaction.domain.InvalidTransactionStateException;
import com.interview.transaction.domain.TransactionNotFoundException;
import com.interview.transaction.service.IdempotencyKeyReusedException;
import com.interview.transaction.service.InvalidRequestException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * One error body for the whole API: RFC 9457 problem details ({@code application/problem+json}). The
 * base class already maps Spring's own exceptions (bad JSON, a wrong type in a parameter, validation)
 * to 400; this adds the business ones on purpose. Anything else stays a 500 with no internals in it.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(TransactionNotFoundException.class)
  ProblemDetail notFound(TransactionNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "Transaction not found", e.getMessage());
  }

  @ExceptionHandler(InvalidTransactionStateException.class)
  ProblemDetail invalidState(InvalidTransactionStateException e) {
    return problem(HttpStatus.CONFLICT, "Not allowed in the current state", e.getMessage());
  }

  @ExceptionHandler(InvalidAmountException.class)
  ProblemDetail invalidAmount(InvalidAmountException e) {
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid amount", e.getMessage());
  }

  @ExceptionHandler(InvalidRequestException.class)
  ProblemDetail invalidRequest(InvalidRequestException e) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
  }

  @ExceptionHandler(IdempotencyKeyReusedException.class)
  ProblemDetail keyReused(IdempotencyKeyReusedException e) {
    return problem(HttpStatus.CONFLICT, "Idempotency key reused", e.getMessage());
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ProblemDetail concurrentChange(OptimisticLockingFailureException e) {
    return problem(HttpStatus.CONFLICT, "Concurrent change",
        "The transaction was changed by another request. Retry with the same Idempotency-Key.");
  }

  /** Two identical requests racing past the idempotency lookup: the unique constraint stops the second. */
  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail duplicate(DataIntegrityViolationException e) {
    log.warn("Constraint violation", e);
    return problem(HttpStatus.CONFLICT, "Conflict",
        "The request conflicts with one in progress. Retry with the same key or reference.");
  }

  /** Anything unexpected: logged with its stack trace, answered without internals. */
  @ExceptionHandler(Exception.class)
  ProblemDetail unexpected(Exception e) {
    log.error("Unexpected error", e);
    return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error", "Something went wrong on our side");
  }

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
      HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "Invalid request", "The request has invalid fields");
    List<String> errors = ex.getBindingResult().getFieldErrors().stream()
        .map(error -> error.getField() + " " + error.getDefaultMessage())
        .sorted()
        .toList();
    body.setProperty("errors", errors);
    return handleExceptionInternal(ex, body, headers, HttpStatus.BAD_REQUEST, request);
  }

  private static ProblemDetail problem(HttpStatus status, String title, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setTitle(title);
    return problem;
  }
}

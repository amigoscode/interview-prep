package com.interview.transaction.api;

import com.interview.transaction.domain.TransactionStatus;
import com.interview.transaction.service.TransactionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The merchant is always the {@code merchant_id} claim of the caller's token, never a parameter or a
 * body field. Errors are turned into responses by {@link ApiExceptionHandler}, not here.
 */
@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionController {

  static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  static final String REPLAYED = "Idempotent-Replayed";

  private static final Logger log = LoggerFactory.getLogger(TransactionController.class);

  private final TransactionService transactionService;

  public TransactionController(TransactionService transactionService) {
    this.transactionService = transactionService;
  }

  @PostMapping("/create")
  public ResponseEntity<TransactionResponse> create(@AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody CreateTransactionRequest request) {
    IdempotentResult<TransactionResponse> result = transactionService.create(merchantId(jwt), request);
    TransactionResponse body = result.body();
    log.info("Create transaction {} for merchant {} reference {} (replayed={})",
        body.id(), body.merchantId(), body.reference(), result.replayed());
    if (result.replayed()) {
      return ResponseEntity.ok().header(REPLAYED, "true").body(body);
    }
    return ResponseEntity.created(URI.create("/api/v1/transactions/" + body.id())).body(body);
  }

  @GetMapping("/{id}")
  public TransactionResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
    return transactionService.get(merchantId(jwt), id);
  }

  @GetMapping
  public List<TransactionResponse> list(@AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) TransactionStatus status,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
    return transactionService.findByMerchant(merchantId(jwt), status, limit);
  }

  @GetMapping("/search")
  public List<TransactionResponse> search(@AuthenticationPrincipal Jwt jwt,
      @RequestParam @Size(min = 1, max = 64) String reference) {
    return transactionService.searchByReference(merchantId(jwt), reference);
  }

  /** {@code amount} in minor units; without it the whole authorisation is captured. */
  @PostMapping("/{id}/capture")
  public TransactionResponse capture(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
      @RequestParam(required = false) Long amount) {
    return transactionService.capture(merchantId(jwt), id, amount);
  }

  @PostMapping("/{id}/refund")
  public ResponseEntity<RefundResponse> refund(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
      @Valid @RequestBody RefundRequest request,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Size(min = 1, max = 255) String idempotencyKey) {
    IdempotentResult<RefundResponse> result =
        transactionService.refund(merchantId(jwt), id, request, idempotencyKey);
    RefundResponse body = result.body();
    log.info("Refund {} of {} on transaction {} (replayed={})", body.id(), body.amount(), id, result.replayed());
    if (result.replayed()) {
      return ResponseEntity.ok().header(REPLAYED, "true").body(body);
    }
    return ResponseEntity.created(URI.create("/api/v1/transactions/" + id + "/refunds/" + body.id())).body(body);
  }

  @PostMapping("/{id}/void")
  public TransactionResponse voidTransaction(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
    return transactionService.voidTransaction(merchantId(jwt), id);
  }

  /** Present on every token: {@code SecurityConfig} rejects tokens without it. */
  private static String merchantId(Jwt jwt) {
    return jwt.getClaimAsString("merchant_id");
  }
}

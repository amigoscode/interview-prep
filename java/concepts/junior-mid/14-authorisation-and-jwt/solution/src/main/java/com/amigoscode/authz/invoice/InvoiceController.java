package com.amigoscode.authz.invoice;

import com.amigoscode.authz.security.Caller;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The merchant's own invoices. Every request here has already passed authentication: Spring
 * Security checked the token before this class runs, and hands it over as {@code @AuthenticationPrincipal Jwt}.
 */
@RestController
@RequestMapping("/invoices")
public class InvoiceController {

    private final InvoiceService invoices;

    public InvoiceController(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @GetMapping
    public List<InvoiceResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return invoices.list(Caller.of(jwt)).stream().map(InvoiceResponse::from).toList();
    }

    @GetMapping("/{id}")
    public InvoiceResponse get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        return InvoiceResponse.from(invoices.get(id, Caller.of(jwt)));
    }

    @PutMapping("/{id}")
    public InvoiceResponse update(@PathVariable long id, @Valid @RequestBody UpdateInvoiceRequest change,
                                  @AuthenticationPrincipal Jwt jwt) {
        return InvoiceResponse.from(invoices.update(id, change, Caller.of(jwt)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        invoices.delete(id, Caller.of(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceResponse create(@Valid @RequestBody CreateInvoiceRequest request, @AuthenticationPrincipal Jwt jwt) {
        return InvoiceResponse.from(invoices.create(request, Caller.of(jwt)));
    }
}

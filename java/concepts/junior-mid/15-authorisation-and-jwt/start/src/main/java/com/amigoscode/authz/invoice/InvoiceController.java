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
import org.springframework.web.bind.annotation.RequestParam;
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

    /**
     * The web app calls GET /invoices. The support team's tool adds ?merchantId= to look at one
     * merchant's invoices.
     *
     * <p>TODO Task 4: whose invoices these are must not be up to the caller.
     */
    @GetMapping
    public List<InvoiceResponse> list(@RequestParam(required = false) String merchantId, @AuthenticationPrincipal Jwt jwt) {
        String merchant = merchantId != null ? merchantId : Caller.of(jwt).merchantId();
        return invoices.list(merchant).stream().map(InvoiceResponse::from).toList();
    }

    @GetMapping("/{id}")
    public InvoiceResponse get(@PathVariable long id) {
        return InvoiceResponse.from(invoices.get(id));
    }

    @PutMapping("/{id}")
    public InvoiceResponse update(@PathVariable long id, @Valid @RequestBody UpdateInvoiceRequest change,
                                  @AuthenticationPrincipal Jwt jwt) {
        return InvoiceResponse.from(invoices.update(id, change, Caller.of(jwt)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        invoices.delete(id);
    }

    /**
     * The JSON body is read straight into the entity. The support tool sends merchantId to create
     * an invoice for a merchant; the web app leaves it out and gets the caller's own merchant.
     *
     * <p>TODO Task 4: the client decides far more here than it should.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceResponse create(@RequestBody Invoice invoice, @AuthenticationPrincipal Jwt jwt) {
        return InvoiceResponse.from(invoices.create(invoice, Caller.of(jwt)));
    }
}

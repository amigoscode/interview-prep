package com.amigoscode.authz.admin;

import com.amigoscode.authz.invoice.InvoiceResponse;
import com.amigoscode.authz.invoice.InvoiceService;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For the platform's support staff: every merchant's invoices. */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final InvoiceService invoices;

    public AdminController(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @GetMapping("/invoices")
    @PreAuthorize("hasRole('ADMIN')")
    public List<InvoiceResponse> allInvoices() {
        return invoices.listAll().stream().map(InvoiceResponse::from).toList();
    }
}

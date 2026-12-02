package com.amigoscode.authz.invoice;

import com.amigoscode.authz.security.Caller;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The invoices. Every request that reaches this class has a valid token: Spring Security has
 * already checked who the caller is.
 *
 * <p>TODO Task 2: a valid token is not the same as "this invoice is yours".
 */
@Service
@Transactional
public class InvoiceService {

    private final InvoiceRepository invoices;

    public InvoiceService(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    @Transactional(readOnly = true)
    public List<Invoice> list(String merchantId) {
        return invoices.findByMerchantIdOrderById(merchantId);
    }

    @Transactional(readOnly = true)
    public Invoice get(long id) {
        return invoices.findById(id).orElseThrow(() -> new InvoiceNotFoundException(id));
    }

    public Invoice update(long id, UpdateInvoiceRequest change, Caller caller) {
        Invoice invoice = get(id);
        invoice.change(change.customer(), change.amountCents(), caller.username());
        return invoice;
    }

    public void delete(long id) {
        invoices.delete(get(id));
    }

    /** Fills in what the client left out, and saves. */
    public Invoice create(Invoice invoice, Caller caller) {
        if (invoice.getMerchantId() == null) {
            invoice.setMerchantId(caller.merchantId());
        }
        if (invoice.getStatus() == null) {
            invoice.setStatus(InvoiceStatus.DRAFT);
        }
        invoice.setUpdatedBy(caller.username());
        return invoices.save(invoice);
    }

    /** Every merchant. Only called from AdminController. */
    @Transactional(readOnly = true)
    public List<Invoice> listAll() {
        return invoices.findAllByOrderById();
    }
}

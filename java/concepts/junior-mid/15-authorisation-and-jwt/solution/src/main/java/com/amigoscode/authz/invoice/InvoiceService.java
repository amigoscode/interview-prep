package com.amigoscode.authz.invoice;

import com.amigoscode.authz.security.Caller;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every method takes the Caller, and every query includes the caller's merchant id. That is the
 * object-level authorisation of this API: not a check that someone might forget, but a WHERE
 * clause that is always there.
 */
@Service
@Transactional
public class InvoiceService {

    private final InvoiceRepository invoices;

    public InvoiceService(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    @Transactional(readOnly = true)
    public List<Invoice> list(Caller caller) {
        return invoices.findByMerchantIdOrderById(caller.merchantId());
    }

    @Transactional(readOnly = true)
    public Invoice get(long id, Caller caller) {
        return find(id, caller);
    }

    public Invoice update(long id, UpdateInvoiceRequest change, Caller caller) {
        Invoice invoice = find(id, caller);
        invoice.change(change.customer(), change.amountCents(), caller.username());
        return invoice;
    }

    public void delete(long id, Caller caller) {
        invoices.delete(find(id, caller));
    }

    public Invoice create(CreateInvoiceRequest request, Caller caller) {
        return invoices.save(new Invoice(caller.merchantId(), request.number(), request.customer(),
                request.amountCents(), InvoiceStatus.DRAFT, caller.username()));
    }

    /** Every merchant. Only called from AdminController, which requires ROLE_ADMIN. */
    @Transactional(readOnly = true)
    public List<Invoice> listAll() {
        return invoices.findAllByOrderById();
    }

    /**
     * Another merchant's invoice is "not found", exactly like an id that does not exist. A 403
     * would tell the caller "this id exists, it just is not yours".
     */
    private Invoice find(long id, Caller caller) {
        return invoices.findByIdAndMerchantId(id, caller.merchantId())
                .orElseThrow(() -> new InvoiceNotFoundException(id));
    }
}

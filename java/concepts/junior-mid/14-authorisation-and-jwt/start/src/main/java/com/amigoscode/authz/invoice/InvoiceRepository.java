package com.amigoscode.authz.invoice;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    List<Invoice> findByMerchantIdOrderById(String merchantId);

    /** Every merchant's invoices. For /admin. */
    List<Invoice> findAllByOrderById();
}

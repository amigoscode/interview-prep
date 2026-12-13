package com.amigoscode.authz.invoice;

import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/**
 * Every read is scoped to one merchant. This extends Repository, not JpaRepository, on purpose:
 * JpaRepository would hand everyone findById, findAll and deleteById, which ignore the merchant.
 * The only query without a merchant is the admin list, and it says so in its name.
 */
public interface InvoiceRepository extends Repository<Invoice, Long> {

    List<Invoice> findByMerchantIdOrderById(String merchantId);

    Optional<Invoice> findByIdAndMerchantId(long id, String merchantId);

    /** Every merchant's invoices. Only for /admin, which checks the ADMIN role first. */
    List<Invoice> findAllByOrderById();

    Invoice save(Invoice invoice);

    void delete(Invoice invoice);
}

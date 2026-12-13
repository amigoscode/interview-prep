package com.amigoscode.migrations.customer;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The same API in every version. Only the CustomerStore behind it changes. */
@RestController
@RequestMapping("/customers")
class CustomerController {

    private final CustomerStore customers;

    CustomerController(CustomerStore customers) {
        this.customers = customers;
    }

    @PostMapping
    ResponseEntity<Customer> create(@RequestBody NewCustomer customer) {
        long id = customers.insert(customer.name(), customer.email());
        return ResponseEntity.status(HttpStatus.CREATED).body(new Customer(id, customer.name(), customer.email()));
    }

    @GetMapping("/{id}")
    ResponseEntity<Customer> find(@PathVariable long id) {
        return ResponseEntity.of(customers.find(id));
    }
}

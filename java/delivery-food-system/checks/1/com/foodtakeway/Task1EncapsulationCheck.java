package com.foodtakeway;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 1: Fix Encapsulation Issues. Run with: ./mvnw test -Dcheck=1 */
class Task1EncapsulationCheck extends CheckApplication {

    @Test
    void theMongoOrderDocumentHasPrivateFieldsWithGetters() {
        List<Class<?>> documents = CheckTypes.mongoDocuments();
        assertThat(documents).as("@Document classes under com.foodtakeway").isNotEmpty();
        documents.forEach(CheckTypes::assertEncapsulated);
    }

    @Test
    void theMongoOrderDocumentHasAnIdField() {
        for (Class<?> document : CheckTypes.mongoDocuments()) {
            assertThat(CheckTypes.hasIdField(document)).as("%s has an @Id field", document.getName()).isTrue();
        }
    }

    @Test
    void orderRequestHasPrivateFieldsWithGetters() {
        List<Class<?>> requests = CheckTypes.named("OrderRequest");
        assertThat(requests).as("a class named OrderRequest under com.foodtakeway").hasSize(1);
        CheckTypes.assertEncapsulated(requests.get(0));
    }

    @Test
    void placingAnOrderStillWorks() {
        assertThat(placeOrder("task1@example.com", "25.0").statusCode()).isBetween(200, 299);
    }
}

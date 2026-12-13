package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.product.Product;
import com.amigoscode.batching.support.IntegrationTest;
import com.amigoscode.batching.support.Rows;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.generator.Generator;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("task2")
class SequenceIdsIT extends IntegrationTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("Batched: 2,000 products are sent as 40 INSERT batches of 50, not 2,000 single INSERTs")
    void insertsAreSentInBatches() {
        Recording recording = record(() -> productImporter.importBatched(Rows.products(2_000)));

        assertThat(recording.roundTrips("insert into product")).as("INSERT round trips\n" + recording.describe()).isEqualTo(40);
        assertThat(recording.largestBatch("insert into product")).as("most rows in one round trip").isEqualTo(50);
        assertThat(count("product")).as("products stored").isEqualTo(2_000);
    }

    @Test
    @DisplayName("Batched: the ids come from a sequence, 50 at a time: at most 41 nextval calls for 2,000 products")
    void idsComeFromTheSequenceFiftyAtATime() {
        Recording recording = record(() -> productImporter.importBatched(Rows.products(2_000)));

        assertThat(recording.roundTrips("select nextval")).as("nextval round trips\n" + recording.describe())
                .isBetween(1, 41);
    }

    @Test
    @DisplayName("Mapping: Product uses a SEQUENCE generator whose allocationSize equals the sequence's INCREMENT BY")
    void allocationSizeMatchesTheSequence() {
        Generator generator = entityManagerFactory.unwrap(SessionFactoryImplementor.class)
                .getMappingMetamodel().getEntityDescriptor(Product.class).getGenerator();

        assertThat(generator).as("the id generator of Product").isInstanceOf(SequenceStyleGenerator.class);
        SequenceStyleGenerator sequence = (SequenceStyleGenerator) generator;
        String name = sequence.getDatabaseStructure().getPhysicalName().getObjectName().getText();
        Long incrementBy = jdbc.queryForObject("select increment_by from pg_sequences where sequencename = ?", Long.class, name);
        assertThat(sequence.getOptimizer().getIncrementSize()).as("allocationSize of " + name)
                .isGreaterThan(1)
                .isEqualTo(incrementBy.intValue());
    }

    @Test
    @DisplayName("Ids: two imports with a plain SQL INSERT in between never hand out the same id twice")
    void idsNeverClash() {
        productImporter.importBatched(Rows.products(1_000, "A-"));
        jdbc.update("insert into product (sku, name, price) values ('PLAIN-1', 'Inserted with plain SQL', 1.00)");
        productImporter.importBatched(Rows.products(1_000, "B-"));

        assertThat(jdbc.queryForObject("select count(distinct id) from product", Long.class))
                .as("distinct ids for 2,001 products").isEqualTo(2_001);
    }
}

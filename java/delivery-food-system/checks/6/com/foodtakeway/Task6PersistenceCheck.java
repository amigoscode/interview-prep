package com.foodtakeway;

import com.fasterxml.jackson.databind.JsonNode;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.net.http.HttpResponse;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 6: Add Proper Persistence with MongoDB. Orders go to MongoDB and can be read back.
 *
 * Run with: ./mvnw test -Dcheck=6
 */
class Task6PersistenceCheck extends CheckApplication {

    private static final Set<String> SYSTEM_DATABASES = Set.of("admin", "config", "local");

    @Autowired
    Environment environment;

    @Test
    void placedOrderCanBeReadBack() {
        String orderId = placeOrderAndGetId("task6@example.com", "33.3");

        HttpResponse<String> response = get("/order/" + orderId);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode order = json(response);
        assertThat(order.path("orderId").asText()).isEqualTo(orderId);
        assertThat(order.path("amount").decimalValue()).isEqualByComparingTo("33.3");
    }

    @Test
    void unknownOrderIs404() {
        assertThat(get("/order/no-such-order").statusCode()).isEqualTo(404);
    }

    @Test
    void placedOrderIsStoredInMongoDb() {
        String orderId = placeOrderAndGetId("task6@example.com", "44.0");

        assertThat(mongoHoldsADocumentMentioning(orderId))
                .as("some MongoDB collection holds a document with id %s", orderId).isTrue();
    }

    @Test
    void placedOrderSurvivesARestart() {
        String orderId = placeOrderAndGetId("task6@example.com", "55.0");

        // A second, brand-new instance of the app: nothing in memory, same MongoDB.
        try (ConfigurableApplicationContext restarted = new SpringApplicationBuilder(DeliveryFoodSystemApplication.class)
                .run("--server.port=0",
                        "--spring.data.mongodb.uri=" + environment.getProperty("spring.data.mongodb.uri"),
                        "--spring.kafka.bootstrap-servers=" + environment.getProperty("spring.kafka.bootstrap-servers"),
                        "--spring.kafka.listener.auto-startup=false")) {
            int restartedPort = ((WebServerApplicationContext) restarted).getWebServer().getPort();

            HttpResponse<String> response = getUrl("http://localhost:" + restartedPort + "/order/" + orderId);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(json(response).path("orderId").asText()).isEqualTo(orderId);
        }
    }

    private static boolean mongoHoldsADocumentMentioning(String orderId) {
        try (MongoClient client = MongoClients.create(MONGO.getConnectionString())) {
            for (String databaseName : client.listDatabaseNames()) {
                if (SYSTEM_DATABASES.contains(databaseName)) {
                    continue;
                }
                MongoDatabase database = client.getDatabase(databaseName);
                for (String collection : database.listCollectionNames()) {
                    for (Document document : database.getCollection(collection).find()) {
                        if (document.toJson().contains(orderId)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}

package com.amigoscode.sqsvisibility.sqs;

import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/** The AWS SDK v2 SQS client, pointed at ElasticMQ. */
@Configuration
public class SqsConfig {

    @Bean
    SqsCallCounter sqsCallCounter() {
        return new SqsCallCounter();
    }

    @Bean(destroyMethod = "close")
    SqsClient sqsClient(@Value("${sqs.endpoint}") String endpoint,
                        @Value("${sqs.region}") String region,
                        @Value("${sqs.access-key}") String accessKey,
                        @Value("${sqs.secret-key}") String secretKey,
                        SqsCallCounter counter) {
        return SqsClient.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                // DEV ONLY: placeholder credentials for the emulator. See application.properties.
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                // A long poll can wait 20 seconds, so the socket must wait longer than that.
                .httpClientBuilder(ApacheHttpClient.builder()
                        .socketTimeout(Duration.ofSeconds(30))
                        .maxConnections(64))
                .overrideConfiguration(config -> config.addExecutionInterceptor(counter))
                .build();
    }
}

package com.amigoscode.interview;

import com.amigoscode.interview.flight.rule.FlightRulesProperties;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Configuration;

import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 11: the limits come from application.yml, bound to a typed, validated record. */
class Task11ConfigurableLimitsTest {

    @Nested
    @SpringBootTest
    class TheShippedConfiguration {

        @Autowired
        FlightRulesProperties properties;

        @Test
        void applicationYmlHoldsTheBriefsValues() {
            assertThat(properties).isEqualTo(FlightRulesProperties.DEFAULTS);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"flight.rules.max-range.large-aircraft-km=5000", "flight.rules.westbound.take-off-before=18:00"})
    class ChangedLimits {

        @Value("${local.server.port}")
        int port;

        @Test
        void aLowerLimitChangesTheVerdictWithNoCodeChange() {
            FlightApi.Response response = new FlightApi(port)
                    .assess(FlightApi.eastbound(FlightApi.KM_7_950 - 20).passengers(200));

            assertThat(response.feasible()).isFalse();
            assertThat(response.feedback().getFirst()).contains("5,000 km");
        }

        @Test
        void aLaterCutOffChangesTheVerdictWithNoCodeChange() {
            assertThat(new FlightApi(port).assess(FlightApi.westbound(FlightApi.KM_2_947).at("17:00")).feasible()).isTrue();
        }
    }

    @Nested
    class InvalidConfigurationFailsAtStartup {

        @Configuration
        @EnableConfigurationProperties(FlightRulesProperties.class)
        static class OnlyTheProperties {
        }

        final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class,
                        ValidationAutoConfiguration.class))
                .withUserConfiguration(OnlyTheProperties.class)
                .withPropertyValues(
                        "flight.rules.max-range.passenger-threshold=150",
                        "flight.rules.max-range.small-aircraft-km=12000",
                        "flight.rules.max-range.large-aircraft-km=8000",
                        "flight.rules.long-distance.threshold-km=9000",
                        "flight.rules.long-distance.earliest-take-off=06:00",
                        "flight.rules.long-distance.latest-take-off=14:00",
                        "flight.rules.westbound.take-off-before=15:00",
                        "flight.rules.westbound.max-distance-km=3000");

        @Test
        void aCompleteConfigurationStarts() {
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(FlightRulesProperties.class)).isEqualTo(FlightRulesProperties.DEFAULTS);
            });
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "flight.rules.max-range.large-aircraft-km=-1",
                "flight.rules.max-range.small-aircraft-km=0",
                "flight.rules.max-range.passenger-threshold=0",
                "flight.rules.long-distance.threshold-km=-9000",
                "flight.rules.westbound.max-distance-km=0",
                "flight.rules.long-distance.earliest-take-off=15:00",
                "flight.rules.long-distance.latest-take-off=25:00",
                "flight.rules.westbound.take-off-before=soon",
                "flight.rules.max-range.large-aircraft-km=lots"})
        void aBadValueStopsTheApplicationFromStarting(String badValue) {
            runner.withPropertyValues(badValue).run(context -> assertThat(context).hasFailed());
        }

        @Test
        void aMissingSectionStopsTheApplicationFromStarting() {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class,
                            ValidationAutoConfiguration.class))
                    .withUserConfiguration(OnlyTheProperties.class)
                    .withPropertyValues("flight.rules.max-range.passenger-threshold=150",
                            "flight.rules.max-range.small-aircraft-km=12000",
                            "flight.rules.max-range.large-aircraft-km=8000")
                    .run(context -> assertThat(context).hasFailed());
        }

        @Test
        void theDefaultsAreTheBriefsValues() {
            assertThat(FlightRulesProperties.DEFAULTS.maxRange().passengerThreshold()).isEqualTo(150);
            assertThat(FlightRulesProperties.DEFAULTS.longDistance().earliestTakeOff()).isEqualTo(LocalTime.of(6, 0));
        }
    }
}

package com.amigoscode.protection.quotes;

import com.amigoscode.protection.quotes.domain.Insurer;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The insurers on the panel, from {@code platform.insurers} in application.yml. */
@ConfigurationProperties("platform")
public record PlatformProperties(List<Insurer> insurers) {
}

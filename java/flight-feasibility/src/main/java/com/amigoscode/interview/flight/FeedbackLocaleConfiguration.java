package com.amigoscode.interview.flight;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

import java.util.List;
import java.util.Locale;

/**
 * Task 13. The feedback language comes from {@code Accept-Language}, limited to the languages there
 * are messages for. Anything else, or no header, is English: both the wording and the number format,
 * so a French caller never gets an English sentence with French separators in it.
 */
@Configuration(proxyBeanMethods = false)
public class FeedbackLocaleConfiguration {

    static final List<Locale> SUPPORTED = List.of(Locale.ENGLISH, Locale.of("es"));

    @Bean
    LocaleResolver localeResolver() {
        AcceptHeaderLocaleResolver resolver = new AcceptHeaderLocaleResolver();
        resolver.setSupportedLocales(SUPPORTED);
        resolver.setDefaultLocale(Locale.ENGLISH);
        return resolver;
    }
}

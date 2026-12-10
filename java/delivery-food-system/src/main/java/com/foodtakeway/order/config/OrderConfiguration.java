package com.foodtakeway.order.config;

import com.foodtakeway.order.domain.DiscountPolicy;
import com.foodtakeway.order.domain.ThresholdDiscountPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OrderConfiguration {

    @Bean
    DiscountPolicy discountPolicy(DiscountProperties properties) {
        return new ThresholdDiscountPolicy(properties.threshold(), properties.percentage());
    }
}

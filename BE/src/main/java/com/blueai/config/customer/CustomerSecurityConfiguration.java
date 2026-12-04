package com.blueai.config.customer;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
public class CustomerSecurityConfiguration {

    @Bean
    FilterRegistrationBean<CustomerApiKeyAuthFilter> customerApiKeyAuthFilterRegistration(
            CustomerApiKeyAuthFilter filter
    ) {
        FilterRegistrationBean<CustomerApiKeyAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    @Order(1)
    SecurityFilterChain customerSecurityFilterChain(
            HttpSecurity http,
            CustomerApiKeyAuthFilter apiKeyAuthFilter
    ) throws Exception {
        return http.securityMatcher(
                        "/api/v1/external/customers/**",
                        "/api/v1/embed/customers/**",
                        "/customer-embed.js"
                )
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(customerPublicCorsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/v1/embed/customers/**", "/customer-embed.js").permitAll()
                        .requestMatchers("/api/v1/external/customers/**").hasAuthority("ROLE_CUSTOMER_INGESTION")
                        .anyRequest().authenticated()
                )
                .addFilterBefore(apiKeyAuthFilter, AnonymousAuthenticationFilter.class)
                .build();
    }

    private CorsConfigurationSource customerPublicCorsConfigurationSource() {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOriginPatterns(List.of("*"));
        cors.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        cors.setAllowedHeaders(List.of(
                "Content-Type",
                "Authorization",
                "X-Customer-Api-Key",
                "X-Api-Token",
                "X-Embed-Api-Token",
                "X-Request-ID",
                "X-Source-Url"
        ));
        cors.setExposedHeaders(List.of("X-Request-ID", "Retry-After"));
        cors.setAllowCredentials(false);
        cors.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/v1/embed/customers/**", cors);
        source.registerCorsConfiguration("/api/v1/external/customers/**", cors);
        source.registerCorsConfiguration("/customer-embed.js", cors);
        return source;
    }
}

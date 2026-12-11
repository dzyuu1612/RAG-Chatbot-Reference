package com.blueai.customer.config;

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
        CorsConfiguration embedCors = new CorsConfiguration();
        embedCors.setAllowedOriginPatterns(List.of("*"));
        embedCors.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        embedCors.setAllowedHeaders(List.of(
                "Content-Type",
                "Accept",
                "X-Embed-Viewer-Token",
                "X-Request-ID",
                "X-Source-Url"
        ));
        embedCors.setExposedHeaders(List.of("X-Request-ID", "Retry-After"));
        embedCors.setAllowCredentials(false);
        embedCors.setMaxAge(3600L);

        CorsConfiguration externalCors = new CorsConfiguration();
        externalCors.setAllowedOriginPatterns(List.of("*"));
        externalCors.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        externalCors.setAllowedHeaders(List.of(
                "Content-Type",
                "Accept",
                "Authorization",
                "X-Customer-Api-Key",
                "X-Request-ID",
                "X-Source-Url"
        ));
        externalCors.setExposedHeaders(List.of("X-Request-ID", "Retry-After"));
        externalCors.setAllowCredentials(false);
        externalCors.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/v1/embed/customers/**", embedCors);
        source.registerCorsConfiguration("/api/v1/external/customers/**", externalCors);
        source.registerCorsConfiguration("/customer-embed.js", embedCors);
        return source;
    }
}

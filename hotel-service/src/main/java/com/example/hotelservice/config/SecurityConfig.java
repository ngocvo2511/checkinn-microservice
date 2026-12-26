package com.example.hotelservice.config;

import com.example.hotelservice.security.JwtMdcFilter;
import com.example.hotelservice.security.TokenRevocationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

        @Bean
        public JwtMdcFilter jwtMdcFilter(JwtDecoder jwtDecoder, TokenRevocationService tokenRevocationService) {
                return new JwtMdcFilter(jwtDecoder, tokenRevocationService);
        }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtMdcFilter jwtMdcFilter) throws Exception {
        AuthorizationManager<RequestAuthorizationContext> adminOnly = (authentication, context) ->
                new AuthorizationDecision(authentication.get() instanceof JwtAuthenticationToken jwt
                        && "ADMIN".equals(jwt.getToken().getClaimAsString("role")));
        AuthorizationManager<RequestAuthorizationContext> bookingServiceOnly = (authentication, context) ->
                new AuthorizationDecision(authentication.get() instanceof JwtAuthenticationToken jwt
                        && "booking-service".equals(jwt.getToken().getSubject())
                        && "BOOKING_SERVICE".equals(jwt.getToken().getClaimAsString("role")));
        AuthorizationManager<RequestAuthorizationContext> revenueServiceOnly = (authentication, context) ->
                new AuthorizationDecision(authentication.get() instanceof JwtAuthenticationToken jwt
                        && "revenue-service".equals(jwt.getToken().getSubject())
                        && "REVENUE_SERVICE".equals(jwt.getToken().getClaimAsString("role")));
        http
                .sessionManagement(session->session.sessionCreationPolicy(org.springframework.security.config.http.SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                                .addFilterBefore(jwtMdcFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/admin/inventory-reviews", "/admin/inventory-reviews/**").access(adminOnly)
                        .requestMatchers("/admin/search-index", "/admin/search-index/**").access(adminOnly)
                        .requestMatchers("/api/v1/{roomId}/inventory-review").authenticated()
                         .requestMatchers("/admin/amenity-catalog", "/admin/amenity-catalog/**", "/admin/amenity-mappings", "/admin/amenity-mappings/**").access(adminOnly)
                        .requestMatchers("/hotels/{hotelId}/amenity-mappings", "/hotels/{hotelId}/amenity-mappings/**").authenticated()
                        .requestMatchers("/hotels/accommodation-type-changes/**").access(adminOnly)
                        .requestMatchers("/hotels/{hotelId}/accommodation-type-changes").authenticated()
                        .requestMatchers("/hotels/legal-changes/**").access(adminOnly)
                        .requestMatchers("/hotels/{hotelId}/legal-changes").authenticated()
                        .requestMatchers("/internal/reports/**").access(revenueServiceOnly)
                        .requestMatchers("/internal/hotels/**").access(bookingServiceOnly)
                        .requestMatchers("/medias/preview", "/api/v1/{roomTypeId}/preview", "/api/v1/hotel/{hotelId}/preview").authenticated()
                        .requestMatchers(HttpMethod.POST, "/medias", "/medias/**").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/medias/**").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/medias/**").authenticated()
                        .requestMatchers("/api/v1/reviews/me", "/api/v1/reviews/owner/**", "/api/v1/reviews/check-booking/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/reviews", "/api/v1/reviews/**").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/reviews/**").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/reviews/**").authenticated()
                        .requestMatchers("/api/v1/availability/hold", "/api/v1/availability/hold/**").access(bookingServiceOnly)
                        .requestMatchers(HttpMethod.POST, "/cities", "/cities/**").access(adminOnly)
                        .requestMatchers(HttpMethod.PUT, "/cities/**").access(adminOnly)
                        .requestMatchers(HttpMethod.DELETE, "/cities/**").access(adminOnly)
                        .requestMatchers(HttpMethod.GET, "/hotels/pending", "/hotels/pending/**").access(adminOnly)
                        .requestMatchers(HttpMethod.PUT, "/hotels/{hotelId}/approve", "/hotels/{hotelId}/deactivate").access(adminOnly)
                        .requestMatchers(HttpMethod.POST, "/hotels/{hotelId}/reject").access(adminOnly)
                        .requestMatchers(HttpMethod.PATCH, "/hotels/{hotelId}/activate").access(adminOnly)
                        .requestMatchers("/hotels/owner", "/hotels/owner/**", "/hotels/{hotelId}/documents", "/hotels/{hotelId}/preview").authenticated()
                        .requestMatchers(HttpMethod.POST, "/hotels", "/hotels/**", "/api/v1").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/hotels/**", "/api/v1/{roomTypeId}",
                                "/api/v1/{roomTypeId}/activate", "/api/v1/{roomTypeId}/deactivate").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/hotels/**").authenticated()
                        .anyRequest().permitAll()
                )
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request,response,error)->{response.setHeader("WWW-Authenticate","Bearer");com.example.hotelservice.api.ApiErrorSupport.write(response,401,request.getRequestURI());})
                        .accessDeniedHandler((request,response,error)->com.example.hotelservice.api.ApiErrorSupport.write(response,403,request.getRequestURI())))
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint((request,response,error)->{response.setHeader("WWW-Authenticate","Bearer");com.example.hotelservice.api.ApiErrorSupport.write(response,401,request.getRequestURI());})
                        .accessDeniedHandler((request,response,error)->com.example.hotelservice.api.ApiErrorSupport.write(response,403,request.getRequestURI()))
                );

        return http.build();
    }
    @Bean
    public JwtDecoder jwtDecoder(@Value("${jwt.secret}") String secret) {
                if (secret == null || secret.isBlank()) {
                        throw new IllegalStateException("jwt.secret is missing or blank");
                }
        SecretKey key = new SecretKeySpec(
                secret.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"
        );
        return NimbusJwtDecoder.withSecretKey(key).build();
    }
}


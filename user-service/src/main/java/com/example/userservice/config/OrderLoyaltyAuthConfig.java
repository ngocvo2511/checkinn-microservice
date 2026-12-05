package com.example.userservice.config;

import com.example.userservice.security.OrderServiceTokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Verifies order-service's token before argument binding, so an unauthenticated caller learns nothing from body or
 * path validation (401 rather than 400).
 */
@Configuration
public class OrderLoyaltyAuthConfig implements WebMvcConfigurer {
    static final String ORDER_LOYALTY_PATHS = "/api/loyalty-points/orders/**";

    // Resolved per request so MVC test slices without the verifier still start; a missing verifier fails closed.
    private final ObjectProvider<OrderServiceTokenVerifier> tokens;

    public OrderLoyaltyAuthConfig(ObjectProvider<OrderServiceTokenVerifier> tokens) { this.tokens = tokens; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                tokens.getObject().verify(request.getHeader("Authorization"));
                return true;
            }
        }).addPathPatterns(ORDER_LOYALTY_PATHS);
    }
}

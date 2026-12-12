package com.example.userservice.config;

import com.example.userservice.security.AccountEndpointAuthFilter;
import com.example.userservice.security.JwtMdcFilter;
import com.example.userservice.security.JwtService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {

    private final JwtMdcFilter jwtMdcFilter;
    private final JwtService jwtService;

    public SecurityConfig(JwtMdcFilter jwtMdcFilter, JwtService jwtService) {
        this.jwtMdcFilter = jwtMdcFilter;
        this.jwtService = jwtService;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        // Disable default login form / basic auth and allow our manual JWT validation in controllers
        http.sessionManagement(session->session.sessionCreationPolicy(org.springframework.security.config.http.SessionCreationPolicy.STATELESS))
            .csrf(AbstractHttpConfigurer::disable)
            .addFilterBefore(jwtMdcFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(new AccountEndpointAuthFilter(jwtService), JwtMdcFilter.class)
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable);
        return http.build();
    }
}

package com.travel.insurance.config;

import com.travel.insurance.auth.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final Environment environment;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(handling ->
                        handling.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/api/v1/auth/**", "/api/v1/mobile/auth/**", "/error",
                            "/api/v1/ussd/**", "/ussd/**").permitAll();
                    auth.requestMatchers("/api/v1/webhooks/biometric-verification").permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/visitors/exempt-nationalities").permitAll();
                    if (!environment.acceptsProfiles(Profiles.of("prod"))) {
                        auth.requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll();
                    }
                    auth.requestMatchers(HttpMethod.POST,"/api/v1/users").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.GET,"/api/v1/users").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/insurers").denyAll();
                    // CONTACT_CENTER may list insurers (paged) — must come BEFORE the broader insurers rule.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/insurers").hasAnyRole("ADMIN", "CONTACT_CENTER", "KENYA_RE");
                    auth.requestMatchers("/api/v1/insurers/**").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/policies").denyAll();
                    // Disable POST create endpoint specifically — must come BEFORE the broader service-providers rule
                    // insurers & service-providers are now create through organization to enable role based system access
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/service-providers").denyAll();
                    // CONTACT_CENTER may list service providers (paged) — must come BEFORE the broader service-providers rule.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/service-providers")
                            .hasAnyRole("ADMIN", "PROVIDER_USER", "CONTACT_CENTER", "VISITOR");
                    // Visitors on the mobile app only need /nearby — must come BEFORE the broader
                    // service-providers rule, which keeps the rest of the CRUD surface ADMIN/PROVIDER_USER-only.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/service-providers/nearby")
                            .hasAnyRole("ADMIN", "PROVIDER_USER", "VISITOR");
                    // A visitor may also open a single provider; this must come AFTER /nearby (same single-segment
                    // pattern) and BEFORE the broader rule below. Edit/delete stay ADMIN/PROVIDER_USER-only.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/service-providers/*")
                            .hasAnyRole("ADMIN", "PROVIDER_USER", "VISITOR");
                    auth.requestMatchers("/api/v1/service-providers/**").hasAnyRole("ADMIN", "PROVIDER_USER");
                    // The OTP list exposes plaintext codes: ADMIN/CONTACT_CENTER only. send/verify stay open to
                    // any authenticated non-KENYA_RE user (providers verify visitors with them).
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/otps").hasAnyRole("ADMIN", "CONTACT_CENTER");
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/icd11-codes/**").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/departments/**", "/api/v1/medical-services/**", "/api/v1/organizations/**", "/api/v1/tourist-attractions/**").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.PUT, "/api/v1/departments/**", "/api/v1/medical-services/**", "/api/v1/organizations/**", "/api/v1/tourist-attractions/**").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.PATCH, "/api/v1/organizations/**").hasRole("ADMIN");
                    auth.requestMatchers(HttpMethod.DELETE, "/api/v1/departments/**", "/api/v1/medical-services/**", "/api/v1/organizations/**", "/api/v1/tourist-attractions/**").hasRole("ADMIN");
                    // Visitors (mobile app) see only their own claims/pre-auths via /mobile/me; the
                    // staff-wide claim and pre-auth endpoints (incl. their /documents) are closed to them.
                    auth.requestMatchers("/api/v1/mobile/me/**").hasRole("VISITOR");
                    // KENYA_RE may read the claims dashboard only; the rest of /claims stays closed to it.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/claims/dashboard/**")
                            .hasAnyRole("ADMIN", "INSURER_USER", "PROVIDER_USER", "CONTACT_CENTER", "KENYA_RE");
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/preauthorizations/dashboard/**")
                            .hasAnyRole("ADMIN", "INSURER_USER", "PROVIDER_USER", "CONTACT_CENTER", "KENYA_RE");
                    auth.requestMatchers("/api/v1/claims/**", "/api/v1/preauthorizations/**")
                            .hasAnyRole("ADMIN", "INSURER_USER", "PROVIDER_USER", "CONTACT_CENTER");
                    // KENYA_RE (reinsurer) is read-only reporting: GET /reports/**, the visitor dashboard
                    // distributions and the insurer list (onboarded-insurers count) only, nothing else.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/reports/**",
                            "/api/v1/visitors/distribution-by-insurer",
                            "/api/v1/visitors/trend-by-insurer",
                            "/api/v1/visitors/distribution-by-country",
                            "/api/v1/visitors/distribution-by-age-group",
                            "/api/v1/visitors/distribution-by-insurer-and-age-group").authenticated();
                    auth.anyRequest().access((authentication, context) -> new AuthorizationDecision(
                            authentication.get().isAuthenticated()
                                    && authentication.get().getAuthorities().stream()
                                    .noneMatch(a -> "ROLE_KENYA_RE".equals(a.getAuthority()))));
                })
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}

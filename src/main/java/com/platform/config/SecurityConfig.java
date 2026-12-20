package com.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Dual authentication configuration: primary Keycloak OAuth2 JWT resource server plus
 * trusted BFF session headers authenticated via HMAC-SHA256 with a +/-300s replay window.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {

    public static final String HEADER_USER_UUID = "X-Auth-User-Uuid";
    public static final String HEADER_USERNAME = "X-Auth-Username";
    public static final String HEADER_FULL_NAME = "X-Auth-Full-Name";
    public static final String HEADER_EMAIL = "X-Auth-Email";
    public static final String HEADER_ROLES = "X-Auth-Roles";
    public static final String HEADER_SIGNATURE = "X-Auth-Signature";
    public static final String HEADER_TIMESTAMP = "X-Auth-Timestamp";
    public static final long MAX_CLOCK_SKEW_SECONDS = 300L;
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.openapi.public-enabled:true}")
    private boolean openapiPublicEnabled = true;

    @Value("${app.security.bff-hmac-secret:}")
    private String bffHmacSecret = "";

    @Autowired
    public SecurityConfig() {}

    public SecurityConfig(boolean openapiPublicEnabled) {
        this(openapiPublicEnabled, "");
    }

    public SecurityConfig(boolean openapiPublicEnabled, String bffHmacSecret) {
        this.openapiPublicEnabled = openapiPublicEnabled;
        this.bffHmacSecret = bffHmacSecret;
    }

    @Override
    public void addResourceHandlers(org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/backend-coverage/**")
                .addResourceLocations("file:/app/reports/backend-coverage/", "classpath:/static/backend-coverage/");
        registry.addResourceHandler("/backend-cucumber/**")
                .addResourceLocations("file:/app/reports/backend-cucumber/", "classpath:/static/backend-cucumber/");
    }

    @Override
    public void addViewControllers(org.springframework.web.servlet.config.annotation.ViewControllerRegistry registry) {
        registry.addRedirectViewController("/backend-coverage", "/backend-coverage/index.html");
        registry.addRedirectViewController("/backend-coverage/", "/backend-coverage/index.html");
        registry.addRedirectViewController("/backend-cucumber", "/backend-cucumber/index.html");
        registry.addRedirectViewController("/backend-cucumber/", "/backend-cucumber/index.html");
    }

    // Stateless API (no session cookies), so CSRF is disabled. POST /users is locked to ADMIN
    // (both cases for Keycloak compatibility) and Swagger is gated by openapiPublicEnabled.
    // BFF header auth runs strictly AFTER BearerTokenAuthenticationFilter so real JWTs take precedence.
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers("/api/v1/public/**", "/actuator/health", "/backend-coverage/**", "/backend-cucumber/**").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/i18n", "/api/v1/i18n/**").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/users", "/api/users").hasAnyRole("ADMIN", "admin");
                if (openapiPublicEnabled) {
                    auth.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
                }
                auth.anyRequest().authenticated();
            })
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> 
                jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())
            ))
            .addFilterAfter(bffSessionHeaderFilter(), BearerTokenAuthenticationFilter.class);
        
        return http.build();
    }

    // Canonical HMAC input format shared with the BFF signer (bffHmac.ts):
    // "userUuid|username|fullName|email|roles|timestamp". Field order must stay identical on both sides.
    public static String buildCanonicalBffPayload(
            String userUuid,
            String username,
            String fullName,
            String email,
            String roles,
            String timestamp
    ) {
        return String.join("|",
                nullToEmpty(userUuid),
                nullToEmpty(username),
                nullToEmpty(fullName),
                nullToEmpty(email),
                nullToEmpty(roles),
                nullToEmpty(timestamp)
        );
    }

    public static String computeHmacSha256Hex(String secret, String payload) {
        return computeHmacHex(HMAC_ALGORITHM, secret, payload);
    }

    static String computeHmacHex(String algorithm, String secret, String payload) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            SecretKeySpec keySpec = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm);
            mac.init(keySpec);
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to compute HMAC signature with algorithm " + algorithm, e);
        }
    }

    private static String nullToEmpty(String value) {
        return value != null ? value : "";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean anyPresent(String... values) {
        for (String value : values) {
            if (value != null) {
                return true;
            }
        }
        return false;
    }

    // Fail closed if HMAC secret or required headers are missing, reject timestamps outside
    // +/-MAX_CLOCK_SKEW_SECONDS (replay protection), and compare digests in constant time
    // via MessageDigest.isEqual to prevent timing attacks.
    private boolean isValidBffSignature(
            String userUuid,
            String username,
            String fullName,
            String email,
            String rolesHeader,
            String signature,
            String timestampHeader
    ) {
        if (isBlank(bffHmacSecret) || isBlank(userUuid) || isBlank(signature) || isBlank(timestampHeader)) {
            return false;
        }
        long timestampSeconds;
        try {
            timestampSeconds = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException e) {
            return false;
        }
        long nowSeconds = Instant.now().getEpochSecond();
        if (Math.abs(nowSeconds - timestampSeconds) > MAX_CLOCK_SKEW_SECONDS) {
            return false;
        }
        String canonicalPayload = buildCanonicalBffPayload(
                userUuid, username, fullName, email, rolesHeader, timestampHeader
        );
        String expectedHex = computeHmacSha256Hex(bffHmacSecret, canonicalPayload);
        return MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                signature.trim().getBytes(StandardCharsets.UTF_8)
        );
    }

    // Filter-chain failures occur before Spring MVC; emit the same RFC 7807 ProblemDetail shape
    // as BaseWebCore.GlobalExceptionHandler manually.
    private void writeUnauthorizedProblem(
            HttpServletRequest request,
            HttpServletResponse response,
            String detail
    ) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "about:blank");
        problem.put("title", "Ikke autoriseret");
        problem.put("status", HttpServletResponse.SC_UNAUTHORIZED);
        problem.put("detail", detail);
        problem.put("instance", request.getRequestURI());
        problem.put("errorCode", "UNAUTHORIZED");
        problem.put("timestamp", Instant.now().toString());
        response.getWriter().write(objectMapper.writeValueAsString(problem));
    }

    // Fail closed: if any X-Auth-* header is present without a valid HMAC signature, reject with 401
    // rather than falling through as anonymous. Once verified, synthesize a Jwt principal matching
    // Keycloak's claim structure (sub + realm_access.roles) so downstream services stay auth-agnostic.
    private OncePerRequestFilter bffSessionHeaderFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilterErrorDispatch() {
                return false;
            }

            @Override
            protected void doFilterInternal(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    FilterChain filterChain
            ) throws ServletException, IOException {
                if (SecurityContextHolder.getContext().getAuthentication() == null) {
                    String userUuid = request.getHeader(HEADER_USER_UUID);
                    String username = request.getHeader(HEADER_USERNAME);
                    String fullName = request.getHeader(HEADER_FULL_NAME);
                    String email = request.getHeader(HEADER_EMAIL);
                    String rolesHeader = request.getHeader(HEADER_ROLES);
                    String signature = request.getHeader(HEADER_SIGNATURE);
                    String timestampHeader = request.getHeader(HEADER_TIMESTAMP);

                    if (anyPresent(userUuid, username, fullName, email, rolesHeader, signature, timestampHeader)) {
                        if (!isValidBffSignature(userUuid, username, fullName, email, rolesHeader, signature, timestampHeader)) {
                            writeUnauthorizedProblem(request, response, "Invalid or missing BFF HMAC authentication signature");
                            return;
                        }

                        List<String> roles = !isBlank(rolesHeader)
                                ? Arrays.stream(rolesHeader.split(","))
                                        .map(String::trim)
                                        .filter(s -> !s.isEmpty())
                                        .collect(Collectors.toList())
                                : List.of("client");

                        Map<String, Object> claims = new HashMap<>();
                        claims.put("sub", userUuid.trim());
                        claims.put("preferred_username", username != null ? username : "client");
                        claims.put("name", fullName != null ? fullName : (username != null ? username : "Client"));
                        claims.put("email", email != null ? email : "client@mail.com");
                        claims.put("realm_access", Map.of("roles", roles));

                        Jwt syntheticJwt = new Jwt(
                                "bff-session-token",
                                Instant.now().minusSeconds(5),
                                Instant.now().plusSeconds(3600),
                                Map.of("alg", "none"),
                                claims
                        );

                        AbstractAuthenticationToken authToken = jwtAuthenticationConverter().convert(syntheticJwt);
                        if (authToken != null) {
                            SecurityContextHolder.getContext().setAuthentication(authToken);
                        }
                    }
                }
                filterChain.doFilter(request, response);
            }
        };
    }

    // Extracts Keycloak realm_access.roles into Spring GrantedAuthorities, ensuring a single ROLE_ prefix.
    @Bean
    public org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter jwtAuthenticationConverter() {
        org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter converter = 
            new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter();
        
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Map<String, Object> realmAccess = jwt.getClaim("realm_access");
            if (realmAccess == null || !(realmAccess.get("roles") instanceof List<?>)) {
                return Collections.emptyList();
            }
            @SuppressWarnings("unchecked")
            List<String> roles = (List<String>) realmAccess.get("roles");
            return roles.stream()
                    .map(roleName -> roleName.startsWith("ROLE_") ? roleName : "ROLE_" + roleName)
                    .map(SimpleGrantedAuthority::new)
                    .collect(Collectors.toList());
        });
        return converter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}


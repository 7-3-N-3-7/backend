package com.platform.features.user;

import com.platform.config.SecurityConfig;
import com.platform.core.BaseDomainCore.DomainException;
import com.platform.features.user.UserFeature.HealthStatusDto;
import com.platform.features.user.UserFeature.ProfileController;
import com.platform.features.user.UserFeature.PublicHealthController;
import com.platform.features.user.UserFeature.SecureDataController;
import com.platform.features.user.UserFeature.SecureDataDto;
import com.platform.features.user.UserFeature.UserController;
import com.platform.features.user.UserFeature.UserDto;
import com.platform.features.user.UserFeature.UserEntity;
import com.platform.features.user.UserFeature.UserProfileDto;
import com.platform.features.user.UserFeature.UserRepository;
import com.platform.features.user.UserFeature.UserService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceTest {

    private static final String TEST_HMAC_SECRET = "unit-test-bff-hmac-secret-at-least-32-bytes";

    private UserRepository userRepository;
    private UserService userService;
    private UserController userController;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        userService = new UserService(userRepository);
        userController = new UserController(userService);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletRequest signedBffRequest(
            String secret,
            String userUuid,
            String username,
            String fullName,
            String email,
            String roles,
            String timestamp
    ) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/user/profile");
        if (userUuid != null) req.addHeader(SecurityConfig.HEADER_USER_UUID, userUuid);
        if (username != null) req.addHeader(SecurityConfig.HEADER_USERNAME, username);
        if (fullName != null) req.addHeader(SecurityConfig.HEADER_FULL_NAME, fullName);
        if (email != null) req.addHeader(SecurityConfig.HEADER_EMAIL, email);
        if (roles != null) req.addHeader(SecurityConfig.HEADER_ROLES, roles);
        if (timestamp != null) req.addHeader(SecurityConfig.HEADER_TIMESTAMP, timestamp);
        String canonical = SecurityConfig.buildCanonicalBffPayload(userUuid, username, fullName, email, roles, timestamp);
        String signature = SecurityConfig.computeHmacSha256Hex(secret, canonical);
        req.addHeader(SecurityConfig.HEADER_SIGNATURE, signature);
        return req;
    }

    @Test
    void userEntityAndUserDtoMustNotContainPasswordField() {
        boolean entityHasPassword = Arrays.stream(UserEntity.class.getDeclaredFields())
                .anyMatch(f -> f.getName().toLowerCase().contains("password"));
        boolean dtoHasPassword = Arrays.stream(UserDto.class.getRecordComponents())
                .anyMatch(c -> c.getName().toLowerCase().contains("password"));
        assertFalse(entityHasPassword, "UserEntity must not store passwords (CWE-256)");
        assertFalse(dtoHasPassword, "UserDto must not carry passwords (CWE-256)");
    }

    @Test
    void createUser_ShouldReturnCreatedUser_WhenAdminCreatesUniqueUserWithValidRole() {
        UUID id = UUID.randomUUID();
        UserDto request = new UserDto("newclient", "CLIENT");

        when(userRepository.existsByUsername("newclient")).thenReturn(false);

        UserEntity savedEntity = new UserEntity(id, "newclient", "CLIENT");
        when(userRepository.save(any(UserEntity.class))).thenReturn(savedEntity);

        UserDto response = userService.createUser(request);

        assertNotNull(response);
        assertEquals(id, response.getId());
        assertEquals("newclient", response.getUsername());
        assertEquals("CLIENT", response.getRole());
        verify(userRepository).save(any(UserEntity.class));

        // Controller create endpoint requires ADMIN role
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")))
        );
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/v1/users")));
        ResponseEntity<UserDto> ctrlResp = userController.create(request);
        assertEquals(HttpStatus.CREATED, ctrlResp.getStatusCode());
        assertEquals("newclient", ctrlResp.getBody().getUsername());
        assertEquals("CLIENT", ctrlResp.getBody().getRole());
        assertEquals(id, ctrlResp.getBody().getId());
    }

    @Test
    void createUser_ViaController_ShouldReturn403_WhenCallerIsClientProviderOrUnauthenticated() {
        UserDto request = new UserDto("blockeduser", "CLIENT");

        // 1. CLIENT role -> 403 Forbidden
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("client1", "n/a", List.of(new SimpleGrantedAuthority("ROLE_CLIENT")))
        );
        DomainException clientEx = assertThrows(DomainException.class, () -> userController.create(request));
        assertEquals(403, clientEx.getStatus());

        // 2. PROVIDER / THERAPIST role -> 403 Forbidden
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("provider1", "n/a", List.of(new SimpleGrantedAuthority("ROLE_PROVIDER")))
        );
        DomainException providerEx = assertThrows(DomainException.class, () -> userController.create(request));
        assertEquals(403, providerEx.getStatus());

        // 3. Null authentication -> 403 Forbidden
        SecurityContextHolder.clearContext();
        DomainException nullAuthEx = assertThrows(DomainException.class, () -> userController.create(request));
        assertEquals(403, nullAuthEx.getStatus());

        // 4. Auth with null authorities -> 403 Forbidden
        Authentication nullAuthoritiesAuth = mock(Authentication.class);
        when(nullAuthoritiesAuth.getAuthorities()).thenReturn(null);
        SecurityContextHolder.getContext().setAuthentication(nullAuthoritiesAuth);
        DomainException nullAuthzEx = assertThrows(DomainException.class, () -> userController.create(request));
        assertEquals(403, nullAuthzEx.getStatus());

        verify(userRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void createUser_ShouldThrowDomainException_WhenUsernameAlreadyExists() {
        UserDto request = new UserDto("existinguser", "CLIENT");
        when(userRepository.existsByUsername("existinguser")).thenReturn(true);

        DomainException exception = assertThrows(DomainException.class, () -> userService.createUser(request));
        assertEquals(400, exception.getStatus());
        assertEquals("username already exists", exception.getMessage());
        verify(userRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void createUser_ShouldThrowDomainException_WhenRoleIsInvalidOrNull() {
        UserDto invalidRoleReq = new UserDto("user1", "INVALID_ROLE");
        DomainException exception = assertThrows(DomainException.class, () -> userService.createUser(invalidRoleReq));
        assertEquals(400, exception.getStatus());
        assertEquals("invalid role", exception.getMessage());

        UserDto nullRoleReq = new UserDto("user1", null);
        assertThrows(DomainException.class, () -> userService.createUser(nullRoleReq));
        verify(userRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void testUserEntityAndControllersAndSecurityConfigBranches() throws Exception {
        UUID userId = UUID.randomUUID();
        UserEntity entity = new UserEntity();
        entity.setId(userId);
        entity.setUsername("u1");
        entity.setRole("ADMIN");
        assertEquals(userId, entity.getId());
        assertEquals("u1", entity.getUsername());
        assertEquals("ADMIN", entity.getRole());

        when(userRepository.findById(userId)).thenReturn(Optional.of(entity));
        when(userRepository.findAll()).thenReturn(List.of(entity));
        when(userRepository.existsById(userId)).thenReturn(true);
        when(userRepository.save(any(UserEntity.class))).thenAnswer(i -> i.getArgument(0));

        assertEquals(HttpStatus.OK, userController.getById(userId).getStatusCode());
        assertEquals(HttpStatus.OK, userController.getAll().getStatusCode());
        assertEquals(HttpStatus.OK, userController.update(userId, new UserDto(userId, "u2", "THERAPIST")).getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, userController.delete(userId).getStatusCode());

        // ProfileController, PublicHealthController, SecureDataController
        ProfileController profileCtrl = new ProfileController();
        assertThrows(DomainException.class, () -> profileCtrl.getUserProfile(null));
        Authentication nonJwtAuth = mock(Authentication.class);
        when(nonJwtAuth.getPrincipal()).thenReturn("anonymous");
        assertThrows(DomainException.class, () -> profileCtrl.getUserProfile(nonJwtAuth));

        Jwt fullJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("sub", userId.toString())
                .claim("email", "real@example.com")
                .claim("name", "Real Name")
                .claim("realm_access", Map.of("roles", List.of("ROLE_therapist")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication fullAuth = mock(Authentication.class);
        when(fullAuth.getPrincipal()).thenReturn(fullJwt);
        UserProfileDto prof1 = profileCtrl.getUserProfile(fullAuth).getBody();
        assertEquals("THERAPIST", prof1.primaryRole());
        assertEquals("real@example.com", prof1.email());
        assertEquals("Real Name", prof1.name());
        assertEquals(userId.toString(), prof1.userUuid());

        Jwt plainRoleJwt = Jwt.withTokenValue("tok-plain")
                .header("alg", "none")
                .claim("sub", userId.toString())
                .claim("email", "   ")
                .claim("name", "   ")
                .claim("realm_access", Map.of("roles", List.of("therapist")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication plainRoleAuth = mock(Authentication.class);
        when(plainRoleAuth.getPrincipal()).thenReturn(plainRoleJwt);
        UserProfileDto prof2 = profileCtrl.getUserProfile(plainRoleAuth).getBody();
        assertEquals("THERAPIST", prof2.primaryRole());
        assertEquals("jesper@example.com", prof2.email());
        assertEquals("Jesper Kock", prof2.name());

        Jwt emptyRolesJwt = Jwt.withTokenValue("tok-empty")
                .header("alg", "none")
                .claim("sub", userId.toString())
                .claim("realm_access", Map.of("roles", List.of()))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication emptyRolesAuth = mock(Authentication.class);
        when(emptyRolesAuth.getPrincipal()).thenReturn(emptyRolesJwt);
        assertEquals("CLIENT", profileCtrl.getUserProfile(emptyRolesAuth).getBody().primaryRole());

        Jwt nonListRolesJwt = Jwt.withTokenValue("tok-nonlist")
                .header("alg", "none")
                .claim("sub", userId.toString())
                .claim("realm_access", Map.of("roles", "invalid"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication nonListRolesAuth = mock(Authentication.class);
        when(nonListRolesAuth.getPrincipal()).thenReturn(nonListRolesJwt);
        assertEquals("CLIENT", profileCtrl.getUserProfile(nonListRolesAuth).getBody().primaryRole());

        Jwt nullRealmJwt = Jwt.withTokenValue("tok-nullrealm")
                .header("alg", "none")
                .claim("sub", userId.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication nullRealmAuth = mock(Authentication.class);
        when(nullRealmAuth.getPrincipal()).thenReturn(nullRealmJwt);
        assertEquals("CLIENT", profileCtrl.getUserProfile(nullRealmAuth).getBody().primaryRole());

        PublicHealthController healthCtrl = new PublicHealthController();
        HealthStatusDto health = healthCtrl.healthCheck().getBody();
        assertEquals("UP", health.status());
        assertEquals("integrate-backend", health.service());

        SecureDataController secureCtrl = new SecureDataController();
        SecureDataDto secure = secureCtrl.getSecureData().getBody();
        assertNotNull(secure.data());

        // SecurityConfig direct unit coverage
        SecurityConfig defaultSecCfg = new SecurityConfig();
        assertNotNull(defaultSecCfg.passwordEncoder());
        SecurityConfig disabledSecCfg = new SecurityConfig(false);
        assertNotNull(disabledSecCfg.passwordEncoder());
        SecurityConfig secCfg = new SecurityConfig(true, TEST_HMAC_SECRET);
        ResourceHandlerRegistry resRegistry = mock(ResourceHandlerRegistry.class);
        ResourceHandlerRegistration resReg = mock(ResourceHandlerRegistration.class);
        when(resRegistry.addResourceHandler(anyString())).thenReturn(resReg);
        secCfg.addResourceHandlers(resRegistry);

        ViewControllerRegistry viewRegistry = mock(ViewControllerRegistry.class);
        secCfg.addViewControllers(viewRegistry);

        assertTrue(secCfg.jwtAuthenticationConverter().convert(nullRealmJwt).getAuthorities().stream()
                .noneMatch(a -> a.getAuthority() != null && a.getAuthority().startsWith("ROLE_")));
        assertTrue(secCfg.jwtAuthenticationConverter().convert(nonListRolesJwt).getAuthorities().stream()
                .noneMatch(a -> a.getAuthority() != null && a.getAuthority().startsWith("ROLE_")));
        assertTrue(secCfg.jwtAuthenticationConverter().convert(fullJwt).getAuthorities().stream()
                .anyMatch(a -> a.getAuthority() != null && a.getAuthority().startsWith("ROLE_")));
        assertTrue(secCfg.jwtAuthenticationConverter().convert(plainRoleJwt).getAuthorities().stream()
                .anyMatch(a -> a.getAuthority() != null && a.getAuthority().startsWith("ROLE_")));

        OncePerRequestFilter bffFilter = ReflectionTestUtils.invokeMethod(secCfg, "bffSessionHeaderFilter");
        Boolean shouldNotFilterErr = ReflectionTestUtils.invokeMethod(bffFilter, "shouldNotFilterErrorDispatch");
        assertFalse(shouldNotFilterErr);

        // 1. Existing auth in context passes through unchanged
        FilterChain existingAuthChain = mock(FilterChain.class);
        SecurityContextHolder.getContext().setAuthentication(fullAuth);
        bffFilter.doFilter(new MockHttpServletRequest("GET", "/api/v1/user/profile"), new MockHttpServletResponse(), existingAuthChain);
        verify(existingAuthChain).doFilter(any(), any());

        // 2. No X-Auth-* headers passes through unauthenticated
        SecurityContextHolder.clearContext();
        FilterChain noHeaderChain = mock(FilterChain.class);
        bffFilter.doFilter(new MockHttpServletRequest("GET", "/api/v1/public/health"), new MockHttpServletResponse(), noHeaderChain);
        verify(noHeaderChain).doFilter(any(), any());
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // 3. Valid HMAC-SHA256 with full headers authenticates
        SecurityContextHolder.clearContext();
        String nowTs = String.valueOf(Instant.now().getEpochSecond());
        MockHttpServletRequest fullReq = signedBffRequest(
                TEST_HMAC_SECRET, userId.toString(), "anders", "Anders Sand", "anders@mail.com", "client, ,therapist", nowTs
        );
        MockHttpServletResponse fullResp = new MockHttpServletResponse();
        FilterChain fullChain = mock(FilterChain.class);
        bffFilter.doFilter(fullReq, fullResp, fullChain);
        verify(fullChain).doFilter(fullReq, fullResp);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());

        // 4. Valid HMAC-SHA256 with minimal headers (null username, fullName, email, roles)
        SecurityContextHolder.clearContext();
        MockHttpServletRequest minReq = signedBffRequest(TEST_HMAC_SECRET, userId.toString(), null, null, null, null, nowTs);
        MockHttpServletResponse minResp = new MockHttpServletResponse();
        FilterChain minChain = mock(FilterChain.class);
        bffFilter.doFilter(minReq, minResp, minChain);
        verify(minChain).doFilter(minReq, minResp);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());

        // 5. Valid HMAC-SHA256 with username present, fullName null, blank roles
        SecurityContextHolder.clearContext();
        MockHttpServletRequest blankRolesReq = signedBffRequest(TEST_HMAC_SECRET, userId.toString(), "anders", null, null, "   ", nowTs);
        MockHttpServletResponse blankRolesResp = new MockHttpServletResponse();
        FilterChain blankRolesChain = mock(FilterChain.class);
        bffFilter.doFilter(blankRolesReq, blankRolesResp, blankRolesChain);
        verify(blankRolesChain).doFilter(blankRolesReq, blankRolesResp);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void bffSessionHeaderFilter_ShouldRejectUnsignedForgedExpiredAndEmptySecretRequestsWith401() throws Exception {
        UUID userId = UUID.randomUUID();
        String nowTs = String.valueOf(Instant.now().getEpochSecond());
        SecurityConfig secCfg = new SecurityConfig(true, TEST_HMAC_SECRET);
        OncePerRequestFilter bffFilter = ReflectionTestUtils.invokeMethod(secCfg, "bffSessionHeaderFilter");

        // (a) Unsigned X-Auth-* headers -> 401 RFC 7807, chain NOT called
        MockHttpServletRequest unsignedReq = new MockHttpServletRequest("GET", "/api/v1/user/profile");
        unsignedReq.addHeader(SecurityConfig.HEADER_USER_UUID, userId.toString());
        unsignedReq.addHeader(SecurityConfig.HEADER_ROLES, "admin");
        MockHttpServletResponse unsignedResp = new MockHttpServletResponse();
        FilterChain unsignedChain = mock(FilterChain.class);
        bffFilter.doFilter(unsignedReq, unsignedResp, unsignedChain);
        assertEquals(401, unsignedResp.getStatus());
        assertEquals("application/problem+json;charset=UTF-8", unsignedResp.getContentType());
        assertTrue(unsignedResp.getContentAsString().contains("\"UNAUTHORIZED\""));
        verify(unsignedChain, never()).doFilter(any(), any());
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // (b) Forged signature -> 401
        MockHttpServletRequest forgedReq = signedBffRequest(
                "wrong-secret-key", userId.toString(), "attacker", "Attacker", "a@evil.com", "admin", nowTs
        );
        MockHttpServletResponse forgedResp = new MockHttpServletResponse();
        FilterChain forgedChain = mock(FilterChain.class);
        bffFilter.doFilter(forgedReq, forgedResp, forgedChain);
        assertEquals(401, forgedResp.getStatus());
        verify(forgedChain, never()).doFilter(any(), any());

        // (c) Expired timestamp (> 300s skew) -> 401
        String expiredTs = String.valueOf(Instant.now().getEpochSecond() - 301);
        MockHttpServletRequest expiredReq = signedBffRequest(
                TEST_HMAC_SECRET, userId.toString(), "anders", "Anders", "anders@mail.com", "client", expiredTs
        );
        MockHttpServletResponse expiredResp = new MockHttpServletResponse();
        FilterChain expiredChain = mock(FilterChain.class);
        bffFilter.doFilter(expiredReq, expiredResp, expiredChain);
        assertEquals(401, expiredResp.getStatus());
        verify(expiredChain, never()).doFilter(any(), any());

        // (c2) Non-numeric timestamp -> 401
        MockHttpServletRequest badTsReq = signedBffRequest(
                TEST_HMAC_SECRET, userId.toString(), "anders", null, null, "client", "not-a-timestamp"
        );
        MockHttpServletResponse badTsResp = new MockHttpServletResponse();
        FilterChain badTsChain = mock(FilterChain.class);
        bffFilter.doFilter(badTsReq, badTsResp, badTsChain);
        assertEquals(401, badTsResp.getStatus());
        verify(badTsChain, never()).doFilter(any(), any());

        // (c3) Missing/blank userUuid or missing timestamp -> 401
        MockHttpServletRequest blankUuidReq = new MockHttpServletRequest("GET", "/api/v1/user/profile");
        blankUuidReq.addHeader(SecurityConfig.HEADER_USER_UUID, "   ");
        blankUuidReq.addHeader(SecurityConfig.HEADER_SIGNATURE, "deadbeef");
        blankUuidReq.addHeader(SecurityConfig.HEADER_TIMESTAMP, nowTs);
        MockHttpServletResponse blankUuidResp = new MockHttpServletResponse();
        FilterChain blankUuidChain = mock(FilterChain.class);
        bffFilter.doFilter(blankUuidReq, blankUuidResp, blankUuidChain);
        assertEquals(401, blankUuidResp.getStatus());
        verify(blankUuidChain, never()).doFilter(any(), any());

        MockHttpServletRequest missingTsReq = new MockHttpServletRequest("GET", "/api/v1/user/profile");
        missingTsReq.addHeader(SecurityConfig.HEADER_USER_UUID, userId.toString());
        missingTsReq.addHeader(SecurityConfig.HEADER_SIGNATURE, "deadbeef");
        MockHttpServletResponse missingTsResp = new MockHttpServletResponse();
        FilterChain missingTsChain = mock(FilterChain.class);
        bffFilter.doFilter(missingTsReq, missingTsResp, missingTsChain);
        assertEquals(401, missingTsResp.getStatus());
        verify(missingTsChain, never()).doFilter(any(), any());

        // (d) Empty/null HMAC secret configured -> 401 even if request is signed
        SecurityConfig emptySecretCfg = new SecurityConfig(true, "   ");
        OncePerRequestFilter emptySecretFilter = ReflectionTestUtils.invokeMethod(emptySecretCfg, "bffSessionHeaderFilter");
        MockHttpServletRequest validSignedReq = signedBffRequest(
                TEST_HMAC_SECRET, userId.toString(), "anders", "Anders", "anders@mail.com", "client", nowTs
        );
        MockHttpServletResponse emptySecretResp = new MockHttpServletResponse();
        FilterChain emptySecretChain = mock(FilterChain.class);
        emptySecretFilter.doFilter(validSignedReq, emptySecretResp, emptySecretChain);
        assertEquals(401, emptySecretResp.getStatus());
        verify(emptySecretChain, never()).doFilter(any(), any());

        // (e) Invalid HMAC algorithm error handling coverage
        assertThrows(IllegalStateException.class, () ->
                ReflectionTestUtils.invokeMethod(SecurityConfig.class, "computeHmacHex", "INVALID-ALG", TEST_HMAC_SECRET, "payload")
        );
    }
}

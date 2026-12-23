package com.iflytek.astron.console.hub.config.security;

import com.iflytek.astron.console.hub.service.aigc.AigcApiKeyService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates the AIGC detection open API ({@code /open-api/aigc/**}) with an API key sent as
 * {@code Authorization: Bearer aigc_...} or {@code X-Api-Key: aigc_...}. The principal is the key's
 * {@link AigcApiKeyService.Principal}.
 */
public class AigcApiKeyAuthenticationFilter extends OncePerRequestFilter {
    public static final String ROLE = "ROLE_AIGC_API";

    private final AigcApiKeyService apiKeyService;
    private final AuthenticationEntryPoint entryPoint;

    public AigcApiKeyAuthenticationFilter(AigcApiKeyService apiKeyService, AuthenticationEntryPoint entryPoint) {
        this.apiKeyService = apiKeyService;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String raw = request.getHeader("X-Api-Key");
        String auth = request.getHeader("Authorization");
        if (StringUtils.isBlank(raw) && StringUtils.startsWithIgnoreCase(auth, "Bearer ")) {
            raw = auth.substring(7).trim();
        }
        AigcApiKeyService.Principal principal = apiKeyService.authenticate(raw);
        if (principal == null) {
            entryPoint.commence(request, response, new BadCredentialsException("Invalid AIGC API key"));
            return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority(ROLE))));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }
}

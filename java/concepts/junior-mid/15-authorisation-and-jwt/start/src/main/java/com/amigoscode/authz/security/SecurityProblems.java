package com.amigoscode.authz.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The 401 and the 403. Both are decided by Spring Security's filters, before any controller runs,
 * so ApiExceptionHandler never sees them.
 *
 * <p>Spring's own bearer-token handlers set the status and the WWW-Authenticate header (RFC 6750),
 * and send no body. This class lets them do exactly that, then adds a ProblemDetail body in the
 * same shape as every other error of this API.
 *
 * <p>401 Unauthorized means "I do not know who you are": no token, or a token I do not trust.
 * 403 Forbidden means "I know who you are, and you may not do this".
 */
@Component
public class SecurityProblems implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final AuthenticationEntryPoint bearerEntryPoint = new BearerTokenAuthenticationEntryPoint();
    private final AccessDeniedHandler bearerAccessDenied = new BearerTokenAccessDeniedHandler();
    private final JsonMapper json = JsonMapper.builder().build();

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException, jakarta.servlet.ServletException {
        bearerEntryPoint.commence(request, response, e);
        String detail = switch (e) {
            case OAuth2AuthenticationException oauth when oauth.getError().getDescription() != null ->
                    oauth.getError().getDescription();
            case InsufficientAuthenticationException ignored -> "No token. Send the header Authorization: Bearer <token>.";
            default -> e.getMessage();
        };
        write(request, response, HttpStatus.UNAUTHORIZED, "Not authenticated", detail);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException, jakarta.servlet.ServletException {
        bearerAccessDenied.handle(request, response, e);
        write(request, response, HttpStatus.FORBIDDEN, "Not allowed",
                "Your token is valid, but it does not allow this request.");
    }

    private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
                       String title, String detail) throws IOException {
        // Same fields, in the same (alphabetical) order, as the ProblemDetail that Spring MVC writes.
        Map<String, Object> problem = new TreeMap<>();
        problem.put("title", title);
        problem.put("status", status.value());
        problem.put("detail", detail);
        problem.put("instance", request.getRequestURI());
        response.setStatus(status.value());
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(json.writeValueAsString(problem));
    }
}

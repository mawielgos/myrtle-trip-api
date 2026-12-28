package com.myrtletrip.system.routing;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Applies ONLY to administrative group requests after security authentication
 * and CSRF validation, before Spring MVC/any persistence context. NOT an
 * auto-registered filter; the routed profile will explicitly install it.
 * The resolver has no request inputs: integration must use the current
 * server-validated OIDC security context and recompute token/MFA evidence
 * each request. Group selection alone conveys no authority.
 *
 * Participant snapshot access and control-plane routes need separate
 * security boundaries; they must not enter this administrative filter.
 */
public final class GroupRequestScopeFilter implements Filter {
    private final GroupRequestScope scope;
    private final Supplier<GroupDatabaseRouter.Identity> verifiedIdentity;

    public GroupRequestScopeFilter(GroupRequestScope scope,
                                   Supplier<GroupDatabaseRouter.Identity> verifiedIdentity) {
        this.scope = Objects.requireNonNull(scope);
        this.verifiedIdentity = Objects.requireNonNull(verifiedIdentity);
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest http) || !(response instanceof HttpServletResponse result)) {
            throw new ServletException("HTTP group request required.");
        }
        result.setHeader("Cache-Control", "no-store");
        // The datasource scope is thread-bound and does not support async or
        // forwarded/error redispatch. No privileged work on those dispatches.
        if (http.getDispatcherType() != DispatcherType.REQUEST || http.isAsyncStarted()) {
            reject(result, HttpServletResponse.SC_FORBIDDEN, "Group access denied.");
            return;
        }
        try {
            var identity = verifiedIdentity.get();
            if (identity == null) throw new GroupRequestScope.Unauthenticated();
            var headers = http.getHeaders(GroupRequestScope.GROUP_HEADER);
            List<String> selections = headers == null ? List.of() : Collections.list(headers);
            scope.inRequest(identity, selections, () -> {
                try {
                    chain.doFilter(new SynchronousRequest(http), result);
                    return null;
                } catch (IOException | ServletException failure) {
                    throw new ChainFailure(failure);
                }
            });
        } catch (GroupRequestScope.Unauthenticated absent) {
            reject(result, HttpServletResponse.SC_UNAUTHORIZED, "Authentication required.");
        } catch (GroupRequestScope.InvalidSelection invalid) {
            reject(result, HttpServletResponse.SC_BAD_REQUEST, "Select one group.");
        } catch (GroupDatabaseRouter.AccessDenied denied) {
            reject(result, HttpServletResponse.SC_FORBIDDEN, "Group access denied.");
        } catch (SQLException unavailable) {
            reject(result, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Group access unavailable.");
        } catch (ChainFailure failure) {
            if (failure.getCause() instanceof IOException io) throw io;
            throw (ServletException) failure.getCause();
        }
    }

    private static void reject(HttpServletResponse response, int status, String safeMessage)
            throws IOException, ServletException {
        if (response.isCommitted()) {
            // Cannot rewrite an already committed response. Do not append any
            // sensitive error detail or treat the request as successful.
            throw new ServletException("Group request could not complete.");
        }
        response.resetBuffer();
        response.setHeader("Cache-Control", "no-store");
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        // All messages originate in this class, never from an exception.
        response.getWriter().write("{\"message\":\"" + safeMessage + "\"}");
    }

    private static final class ChainFailure extends RuntimeException {
        ChainFailure(Exception cause) { super(cause); }
    }

    private static final class SynchronousRequest extends HttpServletRequestWrapper {
        SynchronousRequest(HttpServletRequest request) { super(request); }
        @Override public boolean isAsyncSupported() { return false; }
        @Override public AsyncContext startAsync() { throw new IllegalStateException("Group requests must be synchronous."); }
        @Override public AsyncContext startAsync(ServletRequest req, ServletResponse res) {
            throw new IllegalStateException("Group requests must be synchronous.");
        }
    }
}

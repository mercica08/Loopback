package com.loopback.web;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.security.AnyRole;
import com.loopback.security.AuthUser;
import com.loopback.security.PublicEndpoint;
import com.loopback.security.RequiresRole;

/**
 * Safety net for access control. Every endpoint in every @RestController must be exactly one of:
 *   @PublicEndpoint (no login)  |  @RequiresRole(...) (named roles)  |  @AnyRole (every logged-in user)
 * and every non-public endpoint must take an AuthUser parameter (which forces a valid login).
 * A new endpoint that forgets this fails the build, so a missing role check cannot slip through.
 */
class ControllerGuardTest {

    private static List<Class<?>> controllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Class<?>> found = new ArrayList<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("com.loopback.web")) {
            found.add(Class.forName(bd.getBeanClassName()));
        }
        return found;
    }

    private static boolean isEndpoint(Method m) {
        return m.isAnnotationPresent(GetMapping.class) || m.isAnnotationPresent(PostMapping.class)
                || m.isAnnotationPresent(PutMapping.class) || m.isAnnotationPresent(DeleteMapping.class)
                || m.isAnnotationPresent(PatchMapping.class);
    }

    @Test
    void controllersAreFound() throws Exception {
        assertTrue(controllers().size() >= 9, "expected all controllers, found " + controllers());
    }

    @Test
    void everyEndpointDeclaresItsAccessRule() throws Exception {
        int checked = 0;
        for (Class<?> c : controllers()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!isEndpoint(m)) {
                    continue;
                }
                checked++;
                String name = c.getSimpleName() + "." + m.getName();
                int rules = (m.isAnnotationPresent(PublicEndpoint.class) ? 1 : 0)
                        + (m.isAnnotationPresent(RequiresRole.class) ? 1 : 0)
                        + (m.isAnnotationPresent(AnyRole.class) ? 1 : 0);
                assertTrue(rules == 1, name + " must have exactly one of @PublicEndpoint, @RequiresRole, @AnyRole");
                boolean takesAuthUser = Arrays.stream(m.getParameterTypes()).anyMatch(AuthUser.class::equals);
                if (m.isAnnotationPresent(PublicEndpoint.class)) {
                    assertFalse(takesAuthUser, name + " is public, so it should not need an AuthUser");
                } else {
                    assertTrue(takesAuthUser, name + " is protected, so it must take an AuthUser parameter");
                }
            }
        }
        assertTrue(checked >= 40, "only " + checked + " endpoints were checked");
    }
}

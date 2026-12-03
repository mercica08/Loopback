package com.loopback.security;

import java.util.Arrays;

import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.loopback.exception.BusinessException;
import com.loopback.model.AccountStatus;
import com.loopback.repository.UserRepository;

/**
 * Fills any controller parameter of type AuthUser from the "Authorization: Bearer <token>" header.
 * It also enforces @RequiresRole. Because every protected method must declare an AuthUser
 * parameter, "forgetting the login check" is impossible (and a test verifies it).
 */
@Component
public class AuthUserArgumentResolver implements HandlerMethodArgumentResolver {

    private final JwtService jwt;
    private final UserRepository users;

    public AuthUserArgumentResolver(JwtService jwt, UserRepository users) {
        this.jwt = jwt;
        this.users = users;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return AuthUser.class.equals(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mav,
                                  NativeWebRequest request, WebDataBinderFactory binderFactory) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw BusinessException.unauthorized("Please log in first");
        }
        AuthUser user = jwt.verify(header.substring(7).trim());
        // A suspended or deleted account stops working at once, even with an unexpired token.
        if (users.findStatus(user.userId()).orElse(null) != AccountStatus.ACTIVE) {
            throw BusinessException.forbidden("ACCOUNT_INACTIVE", "Your account is not active.");
        }
        RequiresRole required = parameter.getMethodAnnotation(RequiresRole.class);
        if (required != null && Arrays.stream(required.value()).noneMatch(r -> r == user.role())) {
            throw BusinessException.forbidden("WRONG_ROLE", "Your account type is not allowed to do this");
        }
        return user;
    }
}

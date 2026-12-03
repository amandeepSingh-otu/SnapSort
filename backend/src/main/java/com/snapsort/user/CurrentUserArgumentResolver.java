package com.snapsort.user;

import com.snapsort.common.BadRequestException;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

/** Resolves {@code @CurrentUser long userId}. Missing header means demo user 1. */
@Component
public class CurrentUserArgumentResolver implements HandlerMethodArgumentResolver {

    static final long DEFAULT_USER = 1L;

    private final UserRepository users;

    public CurrentUserArgumentResolver(UserRepository users) {
        this.users = users;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(CurrentUser.class)
                && (parameter.getParameterType() == long.class || parameter.getParameterType() == Long.class);
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mav, NativeWebRequest request,
                                  WebDataBinderFactory binderFactory) {
        long id = parse(request.getHeader(CurrentUser.HEADER));
        if (!users.exists(id)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown user " + id);
        }
        return id;
    }

    static long parse(String header) {
        if (header == null || header.isBlank()) {
            return DEFAULT_USER;
        }
        try {
            long id = Long.parseLong(header.trim());
            if (id <= 0) {
                throw new NumberFormatException();
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BadRequestException("Bad " + CurrentUser.HEADER + " header: expected a positive number");
        }
    }
}

package com.snapsort.user;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code long} controller parameter as the id of the signed-in user.
 *
 * <p>Demo only: the id comes from the {@code X-User-Id} header (users 1 and 2 are seeded in
 * V2__demo_users.sql). To add real auth, change {@link CurrentUserArgumentResolver} to read the id from
 * Spring Security; no controller or query has to change, since every query already filters by it.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface CurrentUser {

    String HEADER = "X-User-Id";
}

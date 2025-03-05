package com.openreconcile.ingest;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a state changing endpoint that needs {@code X-Requested-With: XMLHttpRequest}. By default it also needs
 * a multipart body (uploads). A JSON endpoint sets {@code multipart = false}: Spring MVC then checks the body type.
 * Checked by {@link AjaxHeaderInterceptor} on the resolved handler, so no URL spelling can skip it.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface RequireAjaxHeader {
    /** True (default) when the request must also be multipart/form-data. */
    boolean multipart() default true;
}

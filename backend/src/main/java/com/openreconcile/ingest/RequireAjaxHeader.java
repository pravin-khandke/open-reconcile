package com.openreconcile.ingest;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a state changing endpoint that needs {@code X-Requested-With: XMLHttpRequest} and a multipart body.
 * Checked by {@link AjaxHeaderInterceptor} on the resolved handler, so no URL spelling can skip it.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface RequireAjaxHeader {}

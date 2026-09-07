package com.interviewme.common.util;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Bean Validation marker for Brazilian CPF fields.
 *
 * <p>Accepts the formatted ("123.456.789-00") and unformatted
 * ("12345678900") forms; checksum is verified by {@link CpfValidator}.
 * Null values pass — pair with {@code @NotBlank} when the field is
 * mandatory (e.g. candidate registration). The error message uses the
 * i18n key {@code errors.cpfInvalid} so the frontend can localize the
 * field-level helperText.
 */
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = CpfValidConstraintValidator.class)
public @interface CpfValid {

    String message() default "errors.cpfInvalid";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

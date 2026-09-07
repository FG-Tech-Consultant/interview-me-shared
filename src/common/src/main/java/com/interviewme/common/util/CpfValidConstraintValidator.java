package com.interviewme.common.util;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * Wires {@link CpfValid} to {@link CpfValidator#isValid(String)}.
 *
 * <p>Null values are accepted (use {@code @NotBlank} alongside the marker
 * when the field is required). Empty / blank strings are also accepted so
 * optional fields don't fail validation when the user leaves them blank;
 * the {@code @NotBlank} on candidate registration enforces presence.
 */
public class CpfValidConstraintValidator implements ConstraintValidator<CpfValid, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        return CpfValidator.isValid(value);
    }
}

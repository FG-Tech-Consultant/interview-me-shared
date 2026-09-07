package com.interviewme.moderation.accessibility;

/**
 * Thrown when a brand-color save fails the WCAG 2.1 AA contrast check
 * against white text (ratio &lt; 4.5:1). Carries the actual measured ratio
 * for the GlobalExceptionHandler to surface as a ProblemDetails 400.
 */
public class InvalidContrastException extends RuntimeException {

    private final double actualRatio;
    private final double minimumRatio;

    public InvalidContrastException(double actualRatio, double minimumRatio) {
        super(String.format(
            "Brand color contrast ratio %.2f below required minimum %.2f",
            actualRatio, minimumRatio));
        this.actualRatio = actualRatio;
        this.minimumRatio = minimumRatio;
    }

    public double getActualRatio() {
        return actualRatio;
    }

    public double getMinimumRatio() {
        return minimumRatio;
    }
}

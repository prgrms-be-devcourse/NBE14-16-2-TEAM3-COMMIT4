package com.back.domain.notification.dto;

import com.back.domain.notification.entity.NotificationTiming;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

/** 고를 수 있는 알림 시점(당일, 1일, 3일, 7일 전)만 들어 있어야 한다. 빈 목록은 된다. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = AlertDays.Validator.class)
public @interface AlertDays {

    String message() default "알림 시점은 당일, 1일 전, 3일 전, 7일 전 가운데 골라 주세요.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<AlertDays, List<Integer>> {

        @Override
        public boolean isValid(List<Integer> days, ConstraintValidatorContext context) {
            return days == null
                    || days.stream().allMatch(day -> day != null && NotificationTiming.SELECTABLE_DAYS.contains(day));
        }
    }
}

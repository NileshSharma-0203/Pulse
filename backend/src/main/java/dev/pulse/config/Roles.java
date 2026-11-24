package dev.pulse.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * One container image runs every Pulse process; {@code pulse.roles} decides which background
 * components are active in a given deployment (e.g. ECS "worker" service runs PULSE_ROLES=worker).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@Conditional(Roles.OnRoleCondition.class)
public @interface Roles {
    String value();

    class OnRoleCondition implements Condition {
        @Override
        public boolean matches(ConditionContext ctx, AnnotatedTypeMetadata md) {
            var attrs = md.getAnnotationAttributes(Roles.class.getName());
            if (attrs == null) return true;
            String role = (String) attrs.get("value");
            String configured = ctx.getEnvironment().getProperty("pulse.roles", "");
            for (String r : configured.split(",")) {
                if (r.trim().equalsIgnoreCase(role)) return true;
            }
            return false;
        }
    }
}

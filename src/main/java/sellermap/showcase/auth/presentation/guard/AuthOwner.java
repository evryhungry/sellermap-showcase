package sellermap.showcase.auth.presentation.guard;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuthOwner {

    String userIdPath() default "userId";

    Class<? extends OwnerResolver> resolver() default OwnerResolver.None.class;

    String resourceIdPath() default "";

    AuthGroup group() default AuthGroup.INHERIT;
}

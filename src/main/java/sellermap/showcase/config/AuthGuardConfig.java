package sellermap.showcase.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import sellermap.showcase.auth.presentation.guard.AuthGuardInterceptor;

@Configuration
public class AuthGuardConfig implements WebMvcConfigurer {

    private final AuthGuardInterceptor interceptor;

    public AuthGuardConfig(AuthGuardInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor);
    }
}

package sellermap.showcase.auth.presentation.guard;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 그룹별 모드를 설정에서 읽는다. 그룹 값이 없으면 기본값, 기본값도 없거나 읽을 수 없으면 OBSERVE다.
 * 설정이 빠지거나 오타가 나도 요청을 막는 쪽으로 넘어가지 않는다.
 */
@Component
public class AuthEnforcementModeProvider {

    private static final String PREFIX = "auth.enforcement.mode.";

    private final Environment environment;

    public AuthEnforcementModeProvider(Environment environment) {
        this.environment = environment;
    }

    public EnforcementMode modeOf(AuthGroup group) {
        return EnforcementMode.parse(environment.getProperty(PREFIX + group.name()))
                .or(() -> EnforcementMode.parse(environment.getProperty(PREFIX + "default")))
                .orElse(EnforcementMode.OBSERVE);
    }
}

package sellermap.showcase.payment.iap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IapVerifySwitchTest {

    @Test
    @DisplayName("검증 스위치가 꺼져 있으면 Apple 협력 객체를 건드리지 않고 503이다(꺼진 채 배포)")
    void switchOffIsUnavailable() {
        IapVerifyService off = new IapVerifyService(null, null, null, null, false, 8000);

        assertThatThrownBy(() -> off.verify(1L, "{\"appleJws\":\"x\"}"))
                .isInstanceOfSatisfying(IapException.class,
                        e -> org.assertj.core.api.Assertions.assertThat(e.code()).isEqualTo(IapException.IAP_UNAVAILABLE));
    }
}

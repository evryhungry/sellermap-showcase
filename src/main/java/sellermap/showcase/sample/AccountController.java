package sellermap.showcase.sample;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.guard.AuthGroup;
import sellermap.showcase.guard.AuthGroupOf;
import sellermap.showcase.guard.AuthRequired;
import sellermap.showcase.guard.InternalApi;
import sellermap.showcase.guard.PublicApi;

import java.util.Map;

@RestController
@AuthGroupOf(AuthGroup.USER)
public class AccountController {

    @AuthRequired
    @GetMapping("/me")
    public Map<String, Object> me() {
        return Map.of("ok", true);
    }

    @PublicApi(reason = "프로필 링크로 누구나 여는 스토어 화면")
    @GetMapping("/stores/{handle}")
    public Map<String, Object> store(@PathVariable String handle) {
        return Map.of("handle", handle);
    }

    @InternalApi(verifiedBy = "스토어 알림 서명 검증")
    @PostMapping("/webhooks/store-notifications")
    public Map<String, Object> storeNotification() {
        return Map.of("received", true);
    }
}

package sellermap.showcase.payment.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.auth.presentation.guard.AuthGroup;
import sellermap.showcase.auth.presentation.guard.AuthGroupOf;
import sellermap.showcase.auth.presentation.guard.AuthOwner;
import sellermap.showcase.auth.presentation.guard.PublicApi;

import java.util.List;
import java.util.Map;

@RestController
@AuthGroupOf(AuthGroup.PAYMENT)
public class PaymentController {

    @AuthOwner
    @PostMapping("/payment/refund/{userId}")
    public Map<String, Object> refund(@PathVariable Long userId) {
        return Map.of("userId", userId, "refunded", true);
    }

    @PublicApi(reason = "가격표는 로그인 전 화면에 노출된다")
    @GetMapping("/payment/plans")
    public List<Map<String, Object>> plans() {
        return List.of(Map.of("id", "monthly_pro", "price", 9900));
    }
}

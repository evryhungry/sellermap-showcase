package sellermap.showcase.payment.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.auth.presentation.guard.AuthGroup;
import sellermap.showcase.auth.presentation.guard.AuthGroupOf;
import sellermap.showcase.auth.presentation.guard.AuthOwner;
import sellermap.showcase.auth.presentation.guard.PublicApi;
import sellermap.showcase.payment.service.CheckoutResult;
import sellermap.showcase.payment.service.SubscriptionPaymentService;

import java.util.List;
import java.util.Map;

@RestController
@AuthGroupOf(AuthGroup.PAYMENT)
public class PaymentController {

    private final SubscriptionPaymentService payments;

    public PaymentController(SubscriptionPaymentService payments) {
        this.payments = payments;
    }

    public record RegisterSubscriptionRequest(String subscriptionProductId, String billingKey) {}

    /** 웹 첫 구독. 금액은 서버가 상품으로 정한다. */
    @AuthOwner
    @PostMapping("/subscription/payment-info/{userId}")
    public CheckoutResult registerSubscription(@PathVariable Long userId,
                                               @RequestBody RegisterSubscriptionRequest request) {
        return payments.registerSubscription(userId, request.subscriptionProductId(), request.billingKey());
    }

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

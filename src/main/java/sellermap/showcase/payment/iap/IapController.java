package sellermap.showcase.payment.iap;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.auth.presentation.guard.AuthGroup;
import sellermap.showcase.auth.presentation.guard.AuthGroupOf;
import sellermap.showcase.auth.presentation.guard.AuthRequired;
import sellermap.showcase.auth.presentation.guard.TokenSubjectExtractor;
import sellermap.showcase.payment.iap.contract.IapTransactionResult;

@RestController
@RequestMapping("/payment/iap")
@AuthGroupOf(AuthGroup.PAYMENT)
public class IapController {

    private final IapVerifyService verifies;
    private final TokenSubjectExtractor subject;

    public IapController(IapVerifyService verifies, TokenSubjectExtractor subject) {
        this.verifies = verifies;
        this.subject = subject;
    }

    /**
     * 셀러(모바일 앱). 토큰의 사용자만 요청자가 된다. 요청자는 원장에서 비교에만 쓰이고 소유자를 정하지 않는다.
     * 본문을 문자열로 받아 서비스가 파싱 전 원문을 검사한다. 트랜잭션을 두지 않는다(외부 호출은 DB 트랜잭션 밖).
     */
    @AuthRequired
    @PostMapping("/transactions/verify")
    public IapTransactionResult verify(@RequestBody(required = false) String body, HttpServletRequest request) {
        Long owner = subject.extract(request).subject().orElseThrow(IapException::authRequired);
        return verifies.verify(owner, body);
    }
}

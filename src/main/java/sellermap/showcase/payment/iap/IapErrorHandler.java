package sellermap.showcase.payment.iap;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice(assignableTypes = IapController.class)
public class IapErrorHandler {

    @ExceptionHandler(IapException.class)
    public ResponseEntity<Map<String, Object>> handle(IapException e) {
        return ResponseEntity.status(e.status()).body(Map.of("code", e.code(), "retryable", e.retryable()));
    }
}

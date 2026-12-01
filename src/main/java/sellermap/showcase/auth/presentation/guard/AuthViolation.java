package sellermap.showcase.auth.presentation.guard;

/** 위반 한 건. 경로는 값이 채워지기 전의 패턴으로 남겨 집계가 사용자 ID별로 흩어지지 않게 한다. */
public record AuthViolation(ViolationType type, String httpMethod, String pattern, AuthGroup group, String mode,
                            Long subject, Long target) {
}

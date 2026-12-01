package sellermap.showcase.auth.presentation.guard;

/** 차단 모드를 따로 켜고 끄는 단위. 위험이 큰 그룹부터 차단으로 옮긴다. */
public enum AuthGroup {

    PAYMENT,

    MEDIA,

    USER,

    USER_DESIGN,

    DEFAULT,

    /** 메서드 선언에서만 쓴다. 클래스의 {@link AuthGroupOf}를 따른다는 뜻이다. */
    INHERIT
}

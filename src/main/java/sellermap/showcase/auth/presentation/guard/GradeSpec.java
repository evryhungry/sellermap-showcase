package sellermap.showcase.auth.presentation.guard;

public record GradeSpec(
        AuthGrade grade,
        AuthGroup group,
        String userIdPath,
        Class<? extends OwnerResolver> resolver,
        String resourceIdPath,
        String reason,
        boolean declarationMismatch,
        String declarationMismatchDetail
) {

    public GradeSpec {
        if (grade == null) {
            throw new IllegalArgumentException("GradeSpec 에는 등급이 필요하다");
        }
        if (group == null || group == AuthGroup.INHERIT) {
            throw new IllegalArgumentException(
                    "GradeSpec 의 그룹은 확정값이어야 한다 — INHERIT 는 레지스트리 구축 시 치환된다: " + group);
        }
    }

    public boolean usesResolver() {
        return resolver != null && resolver != OwnerResolver.None.class;
    }

    public boolean requiresToken() {
        return grade == AuthGrade.AUTH_OWNER || grade == AuthGrade.AUTH_REQUIRED
                || grade == AuthGrade.UNCLASSIFIED;
    }

    public boolean declaredTokenFree() {
        return grade == AuthGrade.PUBLIC || grade == AuthGrade.INTERNAL;
    }

    static GradeSpec authOwner(AuthGroup group, String userIdPath,
                               Class<? extends OwnerResolver> resolver, String resourceIdPath,
                               String mismatchDetail) {
        return new GradeSpec(AuthGrade.AUTH_OWNER, group, userIdPath, resolver, resourceIdPath, null,
                mismatchDetail != null, mismatchDetail);
    }

    static GradeSpec authRequired(AuthGroup group) {
        return new GradeSpec(AuthGrade.AUTH_REQUIRED, group, null, OwnerResolver.None.class, "", null,
                false, null);
    }

    static GradeSpec publicApi(AuthGroup group, String reason) {
        return new GradeSpec(AuthGrade.PUBLIC, group, null, OwnerResolver.None.class, "", reason,
                false, null);
    }

    static GradeSpec internalApi(AuthGroup group, String verifiedBy) {
        return new GradeSpec(AuthGrade.INTERNAL, group, null, OwnerResolver.None.class, "", verifiedBy,
                false, null);
    }

    static GradeSpec unclassified(AuthGroup group) {
        return new GradeSpec(AuthGrade.UNCLASSIFIED, group, null, OwnerResolver.None.class, "", null,
                false, null);
    }
}

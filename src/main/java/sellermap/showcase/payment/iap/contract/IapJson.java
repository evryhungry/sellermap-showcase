package sellermap.showcase.payment.iap.contract;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import sellermap.showcase.payment.iap.IapException;

/** IAP 요청의 엄격 파싱. 모르는 키·중복 키·객체가 아닌 본문은 400이다. */
public final class IapJson {

    private static final ObjectMapper STRICT = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private IapJson() {
    }

    public static JsonNode readTree(String body) {
        if (body == null || body.isBlank()) {
            throw IapException.invalid();
        }
        try {
            JsonNode node = STRICT.readTree(body);
            if (node == null || !node.isObject()) {
                throw IapException.invalid();
            }
            return node;
        } catch (IapException e) {
            throw e;
        } catch (Exception e) {
            throw IapException.invalid();
        }
    }

    public static <T> T read(JsonNode node, Class<T> type) {
        try {
            return STRICT.treeToValue(node, type);
        } catch (Exception e) {
            throw IapException.invalid();
        }
    }
}

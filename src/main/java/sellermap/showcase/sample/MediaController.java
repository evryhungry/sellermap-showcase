package sellermap.showcase.sample;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.guard.AuthGroup;
import sellermap.showcase.guard.AuthGroupOf;
import sellermap.showcase.guard.AuthOwner;

import java.util.Map;

@RestController
@AuthGroupOf(AuthGroup.MEDIA)
public class MediaController {

    @AuthOwner(resolver = ImageOwnerResolver.class, resourceIdPath = "imageId")
    @DeleteMapping("/images/{imageId}")
    public Map<String, Object> deleteImage(@PathVariable String imageId) {
        return Map.of("imageId", imageId, "deleted", true);
    }
}

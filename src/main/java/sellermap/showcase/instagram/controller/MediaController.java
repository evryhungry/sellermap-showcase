package sellermap.showcase.instagram.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.auth.presentation.guard.AuthGroup;
import sellermap.showcase.auth.presentation.guard.AuthGroupOf;
import sellermap.showcase.auth.presentation.guard.AuthOwner;
import sellermap.showcase.auth.presentation.guard.resolver.ImageOwnerResolver;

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

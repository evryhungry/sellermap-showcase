package sellermap.showcase.design.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import sellermap.showcase.auth.presentation.guard.AuthGroup;
import sellermap.showcase.auth.presentation.guard.AuthGroupOf;
import sellermap.showcase.auth.presentation.guard.AuthOwner;

import java.util.Map;

@RestController
@AuthGroupOf(AuthGroup.USER_DESIGN)
public class DesignController {

    @AuthOwner(userIdPath = "userId")
    @GetMapping("/users/{userId}/design")
    public Map<String, Object> getUserDesign(@PathVariable Long userId) {
        return Map.of("userId", userId, "theme", "default");
    }
}

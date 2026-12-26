package com.pratham.api_gateway.dashboard;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
class Dashboard {
    @GetMapping({"/", "/dashboard", "/dashboard/"})
    String index() {
        return "redirect:/dashboard/index.html";
    }

    @GetMapping("/dashboard/config")
    @ResponseBody
    Map<String, String> config(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
                               @Value("${dashboard.client-id:het-dashboard}") String client) {
        return Map.of("issuer", issuer, "clientId", client);
    }
}

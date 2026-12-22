package com.shivang.crm.modules.auth.config;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SwaggerProbeController {

    @GetMapping("/api/v1/probe")
    public String probe() {
        return "ok";
    }
}

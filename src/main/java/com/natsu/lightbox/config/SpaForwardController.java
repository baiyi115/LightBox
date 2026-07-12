package com.natsu.lightbox.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class SpaForwardController {

    @GetMapping("/")
    public String index() {
        return "forward:/index.html";
    }

    @GetMapping("/login")
    public String login() {
        return "forward:/index.html";
    }

    @GetMapping("/notes/{noteId:\\d+}")
    public String note() {
        return "forward:/index.html";
    }

    @GetMapping("/share/{token}")
    public String share() {
        return "forward:/index.html";
    }

    @GetMapping({"/demo", "/demo/**"})
    public String demo() {
        return "forward:/index.html";
    }

    @GetMapping({"/admin", "/admin/**"})
    public String admin() {
        return "forward:/index.html";
    }

    @GetMapping("/setup")
    public String setup() {
        return "forward:/index.html";
    }
}

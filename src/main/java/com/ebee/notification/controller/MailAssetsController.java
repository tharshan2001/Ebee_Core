package com.ebee.notification.controller;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * The logo and banner pictures used in emails. Public on purpose (mail apps load them without signing in;
 * see SecurityConfig). Only plain file names of the bundled JPEGs are served.
 */
@RestController
@RequestMapping("/api/mail-assets")
public class MailAssetsController {

    private static final Pattern NAME = Pattern.compile("[a-z0-9-]+\\.jpg");

    @GetMapping("/{name:.+}")
    public ResponseEntity<Resource> picture(@PathVariable String name) {
        Resource file = new ClassPathResource("mail-assets/" + name);
        if (!NAME.matcher(name).matches() || !file.exists()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .body(file);
    }
}

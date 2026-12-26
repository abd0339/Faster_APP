package com.faster.backend.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
@RequiredArgsConstructor
public class FileStorageConfig implements WebMvcConfigurer {

    private final UploadLimit uploadLimit;

    @Value("${app.upload.dir}")
    private String uploadDir;

    // ─── Create upload folders on startup ────────────
    @PostConstruct
    public void init() {
        try {
            createDir(uploadDir);
            createDir(uploadDir + "/items");
            createDir(uploadDir + "/offers");
        } catch (IOException e) {
            // Startup-time failure, not a request — never reaches
            // GlobalExceptionHandler, so this isn't one of the
            // NotFound/Forbidden/Business HTTP exceptions. Same
            // fail-fast-at-boot pattern as JwtUtil.init().
            throw new IllegalStateException(
                "Could not create upload directories: "
                + e.getMessage());
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(uploadLimit);
    }

    // ─── Serve /uploads/** as static files ───────────
    // This makes http://localhost:8080/uploads/items/abc.jpg
    // return the actual file from disk
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String absolutePath = Paths.get(uploadDir)
                .toAbsolutePath().toString();

        registry
            .addResourceHandler("/uploads/**")
            .addResourceLocations("file:" + absolutePath + "/");
    }

    private void createDir(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            Files.createDirectories(p);
        }
    }

    public String getUploadDir() {
        return uploadDir;
    }
}

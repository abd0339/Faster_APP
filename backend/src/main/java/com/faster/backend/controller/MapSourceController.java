package com.faster.backend.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Where the apps load their map pictures from. OpenStreetMap's own server is
 * free but may refuse an app that has become big; with this the source can be
 * changed on the server, without a new version of the apps.
 *
 * Everyone can read a key in this address, like in every map on the web: at
 * the map provider, allow it only for faster-app.org and the apps.
 */
@RestController
public class MapSourceController {

    private final Map<String, String> source;

    public MapSourceController(
            @Value("${map.tiles-url:}") String tilesUrl,
            @Value("${map.attribution:}") String attribution) {
        this.source = Map.of("tilesUrl", tilesUrl.trim(), "attribution", attribution.trim());
    }

    // Empty values mean: the app's own default, OpenStreetMap.
    @GetMapping("/api/map-source")
    public Map<String, String> getMapSource() {
        return source;
    }
}

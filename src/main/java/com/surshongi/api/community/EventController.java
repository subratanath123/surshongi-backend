package com.surshongi.api.community;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EventController {
  private final EventService events;

  public EventController(EventService events) {
    this.events = events;
  }

  @GetMapping({"/community-events", "/api/events"})
  public Map<String, Object> page(
      @RequestParam(name = "id", required = false) String id,
      @RequestParam(name = "q", required = false) String query,
      @RequestParam(name = "lat", required = false) Double lat,
      @RequestParam(name = "lng", required = false) Double lng,
      @RequestParam(name = "cursor", required = false) String cursor,
      @RequestParam(name = "limit", required = false, defaultValue = "10") int limit) {
    if (id != null && !id.isBlank()) {
      Map<String, Object> event = events.one(id.trim());
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("events", event == null ? List.of() : List.of(event));
      body.put("next", null);
      return body;
    }
    return events.page(query, lat, lng, cursor, limit);
  }
}

package com.surshongi.api.community;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class EventService {
  private final CommunityRepository repo;

  public EventService(CommunityRepository repo) {
    this.repo = repo;
  }

  public Map<String, Object> page(String rawQuery, Double lat, Double lng, String cursor, int limit) {
    int size = Math.min(10, Math.max(1, limit));
    String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
    Instant cutoff = Instant.now().minus(6, ChronoUnit.HOURS);
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Map<String, Object> event : repo.events()) {
      Instant when = parse(event.get("startsAt"));
      if (when != null && when.isBefore(cutoff)) continue;
      if (!query.isEmpty() && !haystack(event).contains(query)) continue;
      Map<String, Object> copy = new LinkedHashMap<>(event);
      if (lat != null && lng != null) {
        copy.put("distanceKm", Math.round(km(lat, lng, number(event.get("lat")), number(event.get("lng"))) * 10.0) / 10.0);
      }
      rows.add(copy);
    }
    if (lat != null && lng != null) {
      rows.sort(Comparator.comparingDouble(row -> number(row.get("distanceKm"))));
    }
    int start = 0;
    if (cursor != null && !cursor.isBlank()) {
      for (int i = 0; i < rows.size(); i++) {
        if (cursor.equals(rows.get(i).get("id"))) {
          start = i + 1;
          break;
        }
      }
    }
    int end = Math.min(rows.size(), start + size);
    List<Map<String, Object>> page = new ArrayList<>();
    for (Map<String, Object> row : rows.subList(start, end)) page.add(decorate(row));
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("events", page);
    body.put("next", end < rows.size() && !page.isEmpty() ? page.get(page.size() - 1).get("id") : null);
    return body;
  }

  private Map<String, Object> decorate(Map<String, Object> event) {
    Map<String, Object> copy = new LinkedHashMap<>(event);
    String hostId = String.valueOf(event.get("hostId"));
    List<Map<String, Object>> hosts = repo.usersByIds(List.of(hostId));
    if (!hosts.isEmpty()) {
      Map<String, Object> host = hosts.get(0);
      Map<String, Object> brief = new LinkedHashMap<>();
      brief.put("id", host.get("id"));
      brief.put("name", host.get("name"));
      brief.put("nameBn", host.get("nameBn"));
      brief.put("avatarUrl", host.get("avatarUrl"));
      brief.put("accountKind", host.get("accountKind"));
      copy.put("host", brief);
    }
    return copy;
  }

  private static String haystack(Map<String, Object> event) {
    return (str(event.get("title")) + " " + str(event.get("text")) + " " + str(event.get("placeName"))).toLowerCase(Locale.ROOT);
  }

  private static Instant parse(Object value) {
    if (value == null) return null;
    try {
      return Instant.parse(String.valueOf(value));
    } catch (RuntimeException ex) {
      return null;
    }
  }

  private static double number(Object value) {
    return value instanceof Number n ? n.doubleValue() : 0;
  }

  private static String str(Object value) {
    return value == null ? "" : String.valueOf(value);
  }

  static double km(double lat1, double lng1, double lat2, double lng2) {
    double dLat = Math.toRadians(lat2 - lat1);
    double dLng = Math.toRadians(lng2 - lng1);
    double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
        + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
    return 6371 * 2 * Math.asin(Math.min(1, Math.sqrt(a)));
  }
}

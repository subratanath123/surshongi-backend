package com.surshongi.api.activity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

@Service
public class ActivityService {
  public static final String ADMIN_EMAIL = "shuvra.dev9@gmail.com";
  private static final String COLLECTION = "user_activity";
  private static final long MAX_ROWS = 60_000;
  private static final int TRIM_ROWS = 5_000;
  private static final long SESSION_GAP_MS = 30L * 60 * 1000;
  private static final ZoneId DHAKA = ZoneId.of("Asia/Dhaka");
  private static final Pattern VISITOR = Pattern.compile("^[A-Za-z0-9_-]{8,40}$");
  private static final Set<String> FIXED_SECOND_SEGMENTS = Set.of("new");
  private static final DateTimeFormatter ISO =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

  private final MongoTemplate mongo;

  public ActivityService(MongoTemplate mongo) {
    this.mongo = mongo;
  }

  public boolean isAdmin(String email) {
    return email != null && ADMIN_EMAIL.equals(email.trim().toLowerCase());
  }

  public void record(String action, String userId, String name, String email, String path) {
    record(action, userId, name, email, path, "", "", "");
  }

  public void record(
      String action,
      String userId,
      String name,
      String email,
      String path,
      String visitor,
      String device,
      String locale) {
    String cleanPath = path == null ? "" : path.trim();
    String owner = userId == null ? "" : userId;
    String visitorId = visitor != null && VISITOR.matcher(visitor).matches() ? visitor : "";
    if ("page".equals(action)) {
      int query = cleanPath.indexOf('?');
      if (query >= 0) cleanPath = cleanPath.substring(0, query);
      if (!cleanPath.startsWith("/") || cleanPath.startsWith("//") || cleanPath.length() > 180) return;
      if (cleanPath.startsWith("/api") || cleanPath.startsWith("/auth") || cleanPath.startsWith("/community-")) return;
      Criteria who = owner.isEmpty() ? Criteria.where("visitor").is(visitorId) : Criteria.where("userId").is(owner);
      Query recent = Query.query(new Criteria().andOperator(
          Criteria.where("action").is("page"),
          who,
          Criteria.where("path").is(cleanPath),
          Criteria.where("createdAt").gt(Date.from(Instant.now().minusSeconds(20)))));
      if ((!owner.isEmpty() || !visitorId.isEmpty()) && mongo.exists(recent, COLLECTION)) return;
    }
    Document doc = new Document("_id", "act-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12))
        .append("userId", owner)
        .append("visitor", visitorId)
        .append("name", name == null ? "" : name)
        .append("email", email == null ? "" : email.trim().toLowerCase())
        .append("action", action)
        .append("path", cleanPath)
        .append("device", device == null ? "" : device)
        .append("locale", "bn".equals(locale) || "en".equals(locale) ? locale : "")
        .append("createdAt", new Date());
    mongo.save(doc, COLLECTION);
    if (mongo.estimatedCount(COLLECTION) > MAX_ROWS) {
      Query oldest = new Query().with(Sort.by(Sort.Direction.ASC, "createdAt")).limit(TRIM_ROWS);
      oldest.fields().include("_id");
      List<Object> ids = new ArrayList<>();
      for (Document stale : mongo.find(oldest, Document.class, COLLECTION)) ids.add(stale.get("_id"));
      mongo.remove(Query.query(Criteria.where("_id").in(ids)), COLLECTION);
    }
  }

  public List<Map<String, Object>> recent() {
    Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200);
    List<Map<String, Object>> events = new ArrayList<>();
    for (Document doc : mongo.find(query, Document.class, COLLECTION)) events.add(row(doc));
    return events;
  }

  public List<Map<String, Object>> journey(String actor) {
    Criteria who = new Criteria().orOperator(Criteria.where("userId").is(actor), Criteria.where("visitor").is(actor));
    Query query = Query.query(who).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300);
    List<Map<String, Object>> events = new ArrayList<>();
    for (Document doc : mongo.find(query, Document.class, COLLECTION)) events.add(row(doc));
    java.util.Collections.reverse(events);
    return events;
  }

  public Map<String, Object> stats(int days) {
    int span = Math.max(1, Math.min(days, 90));
    LocalDate today = LocalDate.now(DHAKA);
    LocalDate first = today.minusDays(span - 1L);
    Date since = Date.from(first.atStartOfDay(DHAKA).toInstant());
    Query query = Query.query(Criteria.where("createdAt").gte(since))
        .with(Sort.by(Sort.Direction.ASC, "createdAt"));
    List<Document> docs = mongo.find(query, Document.class, COLLECTION);

    Map<LocalDate, int[]> dailyViews = new LinkedHashMap<>();
    Map<LocalDate, Set<String>> dailyVisitors = new HashMap<>();
    Map<LocalDate, Set<String>> dailyUsers = new HashMap<>();
    for (LocalDate day = first; !day.isAfter(today); day = day.plusDays(1)) {
      dailyViews.put(day, new int[1]);
      dailyVisitors.put(day, new HashSet<>());
      dailyUsers.put(day, new HashSet<>());
    }
    int[] hours = new int[24];
    Map<String, int[]> pageViews = new HashMap<>();
    Map<String, Set<String>> pageVisitors = new HashMap<>();
    Map<String, Integer> flows = new HashMap<>();
    Map<String, Integer> entries = new HashMap<>();
    Map<String, Integer> devices = new LinkedHashMap<>();
    Map<String, Integer> locales = new LinkedHashMap<>();
    Map<String, Map<String, Object>> people = new LinkedHashMap<>();
    Map<String, String> lastPath = new HashMap<>();
    Map<String, Long> lastAt = new HashMap<>();
    Set<String> visitors = new HashSet<>();
    Set<String> users = new HashSet<>();
    int views = 0;
    int logins = 0;
    int sessions = 0;

    for (Document doc : docs) {
      String action = text(doc.get("action"));
      String userId = text(doc.get("userId"));
      String visitor = text(doc.get("visitor"));
      String actor = !userId.isEmpty() ? userId : !visitor.isEmpty() ? "v:" + visitor : "";
      Date created = doc.get("createdAt") instanceof Date date ? date : null;
      if (created == null) continue;
      ZonedDateTime at = created.toInstant().atZone(DHAKA);
      if ("login".equals(action)) {
        logins++;
        continue;
      }
      if (!"page".equals(action)) continue;
      views++;
      String page = normalize(text(doc.get("path")));
      LocalDate day = at.toLocalDate();
      int[] dayCount = dailyViews.get(day);
      if (dayCount != null) dayCount[0]++;
      hours[at.getHour()]++;
      pageViews.computeIfAbsent(page, key -> new int[1])[0]++;
      bump(devices, text(doc.get("device")).isEmpty() ? "unknown" : text(doc.get("device")));
      bump(locales, text(doc.get("locale")).isEmpty() ? "unknown" : text(doc.get("locale")));
      if (actor.isEmpty()) continue;
      visitors.add(actor);
      pageVisitors.computeIfAbsent(page, key -> new HashSet<>()).add(actor);
      if (dailyVisitors.containsKey(day)) dailyVisitors.get(day).add(actor);
      if (!userId.isEmpty()) {
        users.add(userId);
        if (dailyUsers.containsKey(day)) dailyUsers.get(day).add(userId);
        Map<String, Object> person = people.computeIfAbsent(userId, key -> {
          Map<String, Object> fresh = new LinkedHashMap<>();
          fresh.put("id", key);
          fresh.put("views", 0);
          return fresh;
        });
        person.put("name", text(doc.get("name")));
        person.put("email", text(doc.get("email")));
        person.put("views", (int) person.get("views") + 1);
        person.put("lastSeen", ISO.format(created.toInstant()));
        person.put("lastPath", page);
      }
      Long previousAt = lastAt.get(actor);
      String previous = lastPath.get(actor);
      if (previousAt == null || created.getTime() - previousAt > SESSION_GAP_MS) {
        sessions++;
        bump(entries, page);
      } else if (previous != null && !previous.equals(page)) {
        bump(flows, previous + "\u0000" + page);
      }
      lastAt.put(actor, created.getTime());
      lastPath.put(actor, page);
    }

    List<Map<String, Object>> daily = new ArrayList<>();
    for (Map.Entry<LocalDate, int[]> entry : dailyViews.entrySet()) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("date", entry.getKey().toString());
      row.put("views", entry.getValue()[0]);
      row.put("visitors", dailyVisitors.get(entry.getKey()).size());
      row.put("users", dailyUsers.get(entry.getKey()).size());
      daily.add(row);
    }

    List<Map<String, Object>> pages = new ArrayList<>();
    pageViews.entrySet().stream()
        .sorted((a, b) -> Integer.compare(b.getValue()[0], a.getValue()[0]))
        .limit(12)
        .forEach(entry -> {
          Map<String, Object> row = new LinkedHashMap<>();
          row.put("path", entry.getKey());
          row.put("views", entry.getValue()[0]);
          row.put("visitors", pageVisitors.getOrDefault(entry.getKey(), Set.of()).size());
          pages.add(row);
        });

    List<Map<String, Object>> flowRows = new ArrayList<>();
    flows.entrySet().stream()
        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
        .limit(15)
        .forEach(entry -> {
          String[] parts = entry.getKey().split("\u0000", 2);
          Map<String, Object> row = new LinkedHashMap<>();
          row.put("from", parts[0]);
          row.put("to", parts[1]);
          row.put("count", entry.getValue());
          flowRows.add(row);
        });

    List<Map<String, Object>> peopleRows = new ArrayList<>(people.values());
    peopleRows.sort(Comparator.comparingInt((Map<String, Object> row) -> (int) row.get("views")).reversed());

    Map<String, Object> totals = new LinkedHashMap<>();
    totals.put("views", views);
    totals.put("visitors", visitors.size());
    totals.put("users", users.size());
    totals.put("logins", logins);
    totals.put("sessions", sessions);

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("days", span);
    out.put("totals", totals);
    out.put("daily", daily);
    out.put("hours", hours);
    out.put("pages", pages);
    out.put("flows", flowRows);
    out.put("entries", top(entries, 8, "path"));
    out.put("devices", devices);
    out.put("locales", locales);
    out.put("users", peopleRows.subList(0, Math.min(20, peopleRows.size())));
    return out;
  }

  static String normalize(String path) {
    if (path == null || path.isEmpty()) return "/";
    String[] parts = path.split("/");
    List<String> kept = new ArrayList<>();
    for (String part : parts) if (!part.isEmpty()) kept.add(part);
    if (!kept.isEmpty() && ("bn".equals(kept.get(0)) || "en".equals(kept.get(0)))) kept.remove(0);
    if (kept.size() >= 2) {
      String head = kept.get(0);
      boolean idRoute = "u".equals(head) || "events".equals(head) || "groups".equals(head);
      if (idRoute && !FIXED_SECOND_SEGMENTS.contains(kept.get(1))) kept.set(1, ":id");
    }
    return kept.isEmpty() ? "/" : "/" + String.join("/", kept);
  }

  private static List<Map<String, Object>> top(Map<String, Integer> counts, int limit, String key) {
    List<Map<String, Object>> rows = new ArrayList<>();
    counts.entrySet().stream()
        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
        .limit(limit)
        .forEach(entry -> {
          Map<String, Object> row = new LinkedHashMap<>();
          row.put(key, entry.getKey());
          row.put("count", entry.getValue());
          rows.add(row);
        });
    return rows;
  }

  private static void bump(Map<String, Integer> counts, String key) {
    counts.merge(key, 1, Integer::sum);
  }

  private static Map<String, Object> row(Document doc) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", String.valueOf(doc.get("_id")));
    row.put("userId", text(doc.get("userId")));
    row.put("visitor", text(doc.get("visitor")));
    row.put("name", text(doc.get("name")));
    row.put("email", text(doc.get("email")));
    row.put("action", text(doc.get("action")));
    row.put("path", text(doc.get("path")));
    row.put("device", text(doc.get("device")));
    Object created = doc.get("createdAt");
    row.put("createdAt", created instanceof Date date ? ISO.format(date.toInstant()) : "");
    return row;
  }

  private static String text(Object value) {
    return value == null ? "" : String.valueOf(value);
  }
}

package com.surshongi.api.activity;

import com.surshongi.api.community.CommunityRepository;
import com.surshongi.api.session.SessionService;
import com.surshongi.api.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ActivityController {
  private final ActivityService activity;
  private final CommunityRepository repo;
  private final SessionService sessions;

  public ActivityController(ActivityService activity, CommunityRepository repo, SessionService sessions) {
    this.activity = activity;
    this.repo = repo;
    this.sessions = sessions;
  }

  @PostMapping({"/community-activity", "/api/community-activity"})
  public Map<String, Object> record(HttpServletRequest request, @RequestBody Map<String, Object> body) {
    String path = text(body.get("path"));
    String userId = sessions.userId(request);
    String name = "";
    String email = "";
    if (userId != null) {
      Map<String, Object> user = repo.userById(userId);
      if (user != null) {
        name = text(user.get("name"));
        email = text(user.get("email"));
      }
    }
    activity.record(
        "page",
        userId,
        name,
        email,
        path,
        text(body.get("visitor")),
        device(request.getHeader("User-Agent")),
        text(body.get("locale")));
    return Map.of("ok", true);
  }

  @GetMapping({"/community-activity", "/api/community-activity"})
  public Map<String, Object> list(
      HttpServletRequest request,
      @RequestParam(required = false) String view,
      @RequestParam(required = false, defaultValue = "7") int days,
      @RequestParam(required = false) String actor) {
    Map<String, Object> user = requireAdmin(request);
    if ("stats".equals(view)) return activity.stats(days);
    if ("admins".equals(view)) {
      if (!activity.isAdmin(text(user.get("email")))) throw new ApiException(403, "Only the main admin can manage admins.");
      return Map.of("admins", repo.adminUsers(), "superAdmin", ActivityService.ADMIN_EMAIL);
    }
    if ("journey".equals(view)) {
      if (actor == null || actor.isBlank()) throw new ApiException(400, "Pick a person first.");
      return Map.of("events", activity.journey(actor.trim()));
    }
    return Map.of("events", activity.recent());
  }

  @PutMapping({"/community-activity", "/api/community-activity"})
  public Map<String, Object> setAdmin(HttpServletRequest request, @RequestBody Map<String, Object> body) {
    Map<String, Object> me = requireAdmin(request);
    if (!activity.isAdmin(text(me.get("email")))) throw new ApiException(403, "Only the main admin can manage admins.");
    String targetId = text(body.get("userId")).trim();
    Map<String, Object> target = targetId.isEmpty() ? null : repo.userById(targetId);
    if (target == null) throw new ApiException(404, "That person was not found.");
    if (activity.isAdmin(text(target.get("email")))) throw new ApiException(400, "The main admin always stays an admin.");
    if (repo.isGroupAccount(targetId)) {
      throw new ApiException(400, "Only personal accounts can be admins.");
    }
    repo.setAdmin(targetId, Boolean.TRUE.equals(body.get("admin")));
    return Map.of("admins", repo.adminUsers());
  }

  private Map<String, Object> requireAdmin(HttpServletRequest request) {
    String userId = sessions.userId(request);
    Map<String, Object> user = userId == null ? null : repo.userById(userId);
    if (user == null || !(activity.isAdmin(text(user.get("email"))) || Boolean.TRUE.equals(user.get("isAdmin")))) {
      throw new ApiException(403, "This view is only for admin accounts.");
    }
    return user;
  }

  static String device(String agent) {
    if (agent == null || agent.isBlank()) return "";
    String ua = agent.toLowerCase();
    if (ua.contains("ipad") || ua.contains("tablet")) return "tablet";
    if (ua.contains("mobi") || ua.contains("android") || ua.contains("iphone")) return "mobile";
    return "desktop";
  }

  private static String text(Object value) {
    return value == null ? "" : String.valueOf(value);
  }
}

package io.github.haneul.incidentdesk.incident;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.security.Principal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

  private final IncidentQueryService queries;
  private final IncidentStatusService statuses;

  public IncidentController(IncidentQueryService queries, IncidentStatusService statuses) {
    this.queries = queries;
    this.statuses = statuses;
  }

  @GetMapping
  public List<IncidentQueryService.Summary> list(
      @RequestParam(required = false) IncidentStatus status,
      @RequestParam(required = false) Boolean unassigned,
      @RequestParam(defaultValue = "0") @PositiveOrZero long afterId) {
    return queries.list(status, unassigned, afterId);
  }

  @GetMapping("/{incidentId}")
  public IncidentDetailResponse getDetail(
      @PathVariable("incidentId") @Positive(message = "사건 번호는 양의 정수여야 합니다.") Long incidentId) {
    return queries.getDetail(incidentId);
  }

  @GetMapping("/{incidentId}/history")
  public List<IncidentQueryService.HistoryEntry> getHistory(
      @PathVariable("incidentId") @Positive Long incidentId,
      @RequestParam(name = "afterId", defaultValue = "0") @PositiveOrZero long afterId) {
    return queries.getHistory(incidentId, afterId);
  }

  @PostMapping("/{incidentId}/acknowledge")
  public StatusResponse acknowledge(
      @PathVariable("incidentId") @Positive Long incidentId, Principal principal) {
    return new StatusResponse(incidentId, statuses.acknowledge(incidentId, principal.getName()));
  }

  @PostMapping("/{incidentId}/resolve")
  public StatusResponse resolve(
      @PathVariable("incidentId") @Positive Long incidentId, Principal principal) {
    return new StatusResponse(incidentId, statuses.resolve(incidentId, principal.getName()));
  }

  @PostMapping("/{incidentId}/assign")
  public AssignmentResponse assign(
      @PathVariable("incidentId") @Positive Long incidentId,
      @Valid @RequestBody AssignmentRequest request,
      Principal principal) {
    if (!principal.getName().equals(request.assigneeKey())) {
      throw new IncidentAccessDeniedException();
    }

    statuses.assign(incidentId, principal.getName());

    return new AssignmentResponse(incidentId, principal.getName());
  }

  @PostMapping("/{incidentId}/transfer")
  public AssignmentResponse transfer(
      @PathVariable("incidentId") @Positive Long incidentId,
      @Valid @RequestBody TransferRequest request,
      Principal principal) {
    statuses.transfer(incidentId, principal.getName(), request.nextAssignee());

    return new AssignmentResponse(incidentId, request.nextAssignee());
  }

  public record TransferRequest(
      @NotBlank @Pattern(regexp = "[a-z0-9-]{1,100}") String nextAssignee) {}

  public record AssignmentRequest(
      @NotBlank @Pattern(regexp = "[a-z0-9-]{1,100}") String assigneeKey) {}

  public record AssignmentResponse(Long incidentId, String assigneeKey) {}

  public record StatusResponse(Long incidentId, String status) {}
}

package io.github.haneul.incidentdesk.incident;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "incidents")
public class Incident {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "service_key", nullable = false, length = 100)
  private String serviceKey;

  @Column(name = "incident_key", length = 100)
  private String incidentKey;

  @Column(nullable = false, length = 200)
  private String title;

  // enum의 이름을 기존 VARCHAR 컬럼에 저장한다.
  @Column(nullable = false, length = 20)
  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  private IncidentStatus status;

  @Column(name = "assignee_key", length = 100)
  private String assigneeKey;

  @Column(name = "created_at", nullable = false)
  private LocalDateTime createdAt;

  protected Incident() {}

  public Incident(String serviceKey, String title, LocalDateTime createdAt, String incidentKey) {
    this.serviceKey = Objects.requireNonNull(serviceKey);
    this.incidentKey = incidentKey;
    this.title = Objects.requireNonNull(title);
    this.status = IncidentStatus.OPEN;
    this.createdAt = Objects.requireNonNull(createdAt);
  }

  public Long getId() {
    return id;
  }

  public String getServiceKey() {
    return serviceKey;
  }

  public String getIncidentKey() {
    return incidentKey;
  }

  public String getTitle() {
    return title;
  }

  public IncidentStatus getStatus() {
    return status;
  }

  public String getAssigneeKey() {
    return assigneeKey;
  }

  public LocalDateTime getCreatedAt() {
    return createdAt;
  }
}

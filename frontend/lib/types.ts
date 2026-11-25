export type Role = "OWNER" | "ADMIN" | "DEVELOPER" | "VIEWER";
export type Plan = "FREE" | "PRO" | "TEAM";
export type MonitorStatus = "PENDING" | "OPERATIONAL" | "DEGRADED" | "DOWN" | "PAUSED" | "MAINTENANCE" | "UNKNOWN";
export type MonitorType = "HTTP" | "KEYWORD" | "JSON" | "TCP" | "DNS" | "SSL" | "HEARTBEAT";
export type Severity = "INFORMATIONAL" | "WARNING" | "MAJOR" | "CRITICAL";

export interface User {
  id: string;
  email: string;
  fullName: string;
  avatarUrl: string | null;
  emailVerified: boolean;
  hasPassword: boolean;
  twoFactorEnabled: boolean;
  createdAt: string;
}

/** Either a session, or (mfaRequired) a short-lived challenge to complete at /auth/mfa/verify. */
export interface AuthResponse {
  accessToken: string | null;
  expiresIn: number;
  user: User | null;
  mfaRequired?: boolean;
  mfaToken?: string | null;
}

export interface PlanLimits {
  maxMonitors: number;
  minIntervalSeconds: number;
  retentionDays: number;
  maxStatusPages: number;
  maxMembers: number;
  apiAccess: boolean;
  channelTypes: string[];
}

export interface Organization {
  id: string;
  name: string;
  slug: string;
  plan: Plan;
  role: Role | null;
  createdAt: string;
  limits: PlanLimits;
}

export interface Assertion {
  type: "BODY_CONTAINS" | "BODY_NOT_CONTAINS" | "JSON_PATH_EQUALS" | "JSON_PATH_NOT_EQUALS" | "JSON_PATH_EXISTS" | "HEADER_CONTAINS";
  path?: string | null;
  value?: string | null;
}

export interface Monitor {
  id: string;
  name: string;
  monitorType: MonitorType;
  targetUrl: string;
  httpMethod: string;
  requestHeaders: Record<string, string>;
  requestBody: string | null;
  expectedStatusCodes: number[];
  responseAssertions: Assertion[];
  intervalSeconds: number;
  timeoutMs: number;
  failureThreshold: number;
  recoveryThreshold: number;
  latencyThresholdMs: number | null;
  followRedirects: boolean;
  sslExpiryDays: number;
  heartbeatUrl: string | null;
  monitoringRegion: string;
  tags: string[];
  notificationChannelIds: string[];
  targetAuthorized: boolean;
  currentStatus: MonitorStatus;
  active: boolean;
  lastCheckedAt: string | null;
  lastResponseTimeMs: number | null;
  nextCheckAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface HealthCheck {
  id: string;
  checkedAt: string;
  successful: boolean;
  responseTimeMs: number | null;
  httpStatusCode: number | null;
  dnsTimeMs: number | null;
  connectionTimeMs: number | null;
  tlsTimeMs: number | null;
  ttfbMs: number | null;
  responseSizeBytes: number | null;
  errorType: string | null;
  errorMessage: string | null;
  region: string;
  inMaintenance: boolean;
}

export interface TimelineEvent {
  id: string;
  eventType: string;
  description: string | null;
  userId: string | null;
  userName: string | null;
  createdAt: string;
}

export interface Incident {
  id: string;
  monitorId: string | null;
  monitorName: string | null;
  incidentType: string;
  title: string;
  description: string | null;
  severity: Severity;
  status: "OPEN" | "ACKNOWLEDGED" | "RESOLVED";
  assignedTo: string | null;
  assignedToName: string | null;
  startedAt: string;
  acknowledgedAt: string | null;
  resolvedAt: string | null;
  durationSeconds: number | null;
  timeline: TimelineEvent[] | null;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface LatencyPoint {
  t: string;
  avg: number | null;
  p95: number | null;
  checks: number;
  failures: number;
}

export interface UptimeSummary {
  monitorId: string;
  monitorName: string;
  uptimePercentage: number | null;
  eligibleSeconds: number;
  downtimeSeconds: number;
  maintenanceSeconds: number;
  totalChecks: number;
  successfulChecks: number;
  failedChecks: number;
  expectedChecks: number;
  coveragePercentage: number | null;
  incidents: number;
}

export interface LatencyReport {
  monitorId: string;
  from: string;
  to: string;
  bucketSeconds: number;
  stats: {
    min: number | null;
    avg: number | null;
    max: number | null;
    p50: number | null;
    p90: number | null;
    p95: number | null;
    p99: number | null;
    totalChecks: number;
    successfulChecks: number;
    successRate: number | null;
    source: string;
  };
  series: LatencyPoint[];
  distribution: { label: string; count: number }[];
}

export interface Overview {
  totalMonitors: number;
  activeMonitors: number;
  statusCounts: Partial<Record<MonitorStatus, number>>;
  averageResponseTimeMs: number | null;
  uptimePercentage: number | null;
  activeIncidents: number;
  checksLast24h: number;
  failedChecksLast24h: number;
  latency24h: LatencyPoint[];
  monitors: UptimeSummary[];
}

export interface DailyUptime {
  date: string;
  uptimePercentage: number | null;
  downtimeSeconds: number;
  incidents: number;
}

export interface Channel {
  id: string;
  channelType: "EMAIL" | "SLACK" | "DISCORD" | "WEBHOOK";
  channelName: string;
  configPreview: string;
  active: boolean;
  createdAt: string;
}

export interface Delivery {
  id: string;
  incidentId: string | null;
  channelId: string;
  channelName: string;
  channelType: string;
  eventType: string;
  status: string;
  attemptCount: number;
  lastAttemptAt: string | null;
  deliveredAt: string | null;
  error: string | null;
  createdAt: string;
}

export interface Member {
  id: string;
  userId: string;
  email: string;
  fullName: string;
  avatarUrl: string | null;
  role: Role;
  status: string;
  joinedAt: string;
}

export interface Invitation {
  id: string;
  email: string;
  role: Role;
  status: string;
  expiresAt: string;
  createdAt: string;
}

export interface ApiKey {
  id: string;
  name: string;
  keyPrefix: string;
  scopes: string[];
  lastUsedAt: string | null;
  usageCount: number;
  expiresAt: string | null;
  revokedAt: string | null;
  createdAt: string;
}

export interface AuditLog {
  id: string;
  userId: string | null;
  apiKeyId: string | null;
  action: string;
  resourceType: string | null;
  resourceId: string | null;
  ipAddress: string | null;
  metadata: Record<string, unknown>;
  createdAt: string;
}

export interface StatusPageConfig {
  id: string;
  name: string;
  slug: string;
  customDomain: string | null;
  description: string | null;
  announcement: string | null;
  branding: { logoUrl?: string; accentColor?: string; websiteUrl?: string };
  isPublic: boolean;
  components: { id: string; monitorId: string; name: string; description: string | null; displayOrder: number }[];
}

export interface MaintenanceWindow {
  id: string;
  title: string;
  description: string | null;
  startsAt: string;
  endsAt: string;
  frequency: "DAILY" | "WEEKLY" | null;
  until: string | null;
  excludeFromUptime: boolean;
  monitorIds: string[];
  status: "SCHEDULED" | "IN_PROGRESS" | "COMPLETED";
}

export interface PublicStatus {
  name: string;
  description: string | null;
  announcement: string | null;
  branding: { logoUrl?: string; accentColor?: string; websiteUrl?: string };
  overallStatus: "OPERATIONAL" | "DEGRADED_PERFORMANCE" | "MAJOR_OUTAGE" | "UNDER_MAINTENANCE" | "UNKNOWN";
  components: { name: string; description: string | null; status: string; uptime90d: number | null; daily: DailyUptime[] }[];
  activeIncidents: PublicIncident[];
  recentIncidents: PublicIncident[];
  maintenance: { title: string; description: string | null; startsAt: string; endsAt: string; status: string }[];
  generatedAt: string;
}

export interface PublicIncident {
  title: string;
  severity: Severity;
  status: string;
  component: string;
  startedAt: string;
  resolvedAt: string | null;
  updates: { type: string; message: string; at: string }[];
}

export interface ApiErrorBody {
  code: string;
  message: string;
  requestId?: string;
  fieldErrors?: Record<string, string> | null;
}

export interface MfaSetup {
  secret: string;
  otpauthUri: string;
}

export interface SubscriptionPreferences {
  email: string;
  statusPageName: string;
  statusPageSlug: string;
  notifyIncidents: boolean;
  notifyMaintenance: boolean;
  confirmed: boolean;
  unsubscribed: boolean;
}

export interface AdminUsage {
  controls: { scheduling_paused: boolean; checks_paused: boolean };
  activeMonitors: number;
  checksLastHour: number;
  topOrganizations: { id: string; name: string; plan: string; suspended_at: string | null; active_monitors: number; checks_last_hour: number }[];
  topDestinations: { target_host: string; monitors: number; organizations: number; requests_per_hour: number }[];
  recentActions: { admin_email: string; action: string; target_type: string; target_id: string | null; reason: string | null; created_at: string }[];
}

/** FaultLens v1 — experimental, rule-based diagnosis (see docs/features/faultlens.md). */
export interface FaultLensFinding {
  kind: "FAILURE_LOCATION" | "MIXED_FAILURES" | "INTERMITTENT" | "LATENCY_REGRESSION";
  phase: "DNS" | "CONNECTION" | "TLS" | "SERVER" | "RESPONSE" | "CONFIGURATION" | "HEARTBEAT" | "UNKNOWN";
  title: string;
  detail: string;
  confidence: "LOW" | "MEDIUM" | "HIGH";
  evidence: Record<string, unknown>;
}

export interface FaultLensReport {
  experimental: boolean;
  from: string | null;
  to: string | null;
  checks: number;
  failures: number;
  findings: FaultLensFinding[];
  method: string;
}

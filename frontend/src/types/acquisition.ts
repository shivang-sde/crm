import z from "zod";

export type LeadIngestionTransportType =
  | "WEBHOOK"
  | "API"
  | "FORM"
  | "CONNECTOR"
  | "POLLING"
  | "IMPORT";

export const leadIngestionTransportTypes: LeadIngestionTransportType[] = [
  "WEBHOOK",
  "API",
  "FORM",
  "CONNECTOR",
  "POLLING",
  "IMPORT",
];

// Types shown in the create-source selector. Public Form and Polling remain in
// the union above only so existing records can still be displayed.
export const selectableAcquisitionTransportTypes: LeadIngestionTransportType[] = [
  "WEBHOOK",
  "API",
  "IMPORT",
];

export interface LeadIngestionConfigResponse {
  id: string;
  name: string;
  transportType: LeadIngestionTransportType;
  publicKey: string | null;
  inboundPath?: string | null;
  active?: boolean | null;
  settings?: Record<string, unknown> | null;
  createdAt: string;
  updatedAt: string;
}

export interface LeadIngestionConfigCreateRequest {
  name: string;
  transportType: LeadIngestionTransportType;
  active?: boolean | null;
  settings?: Record<string, unknown> | null;
}

export type LeadIngestionConfigUpdateRequest = LeadIngestionConfigCreateRequest;

export const acquisitionConfigSchema = z.object({
  name: z
    .string()
    .trim()
    .min(1, { message: "Configuration name is required" })
    .max(200, { message: "Configuration name cannot exceed 200 characters" }),
  transportType: z.enum([
    "WEBHOOK",
    "API",
    "FORM",
    "CONNECTOR",
    "POLLING",
    "IMPORT",
  ]),
  active: z.boolean(),
});

export type AcquisitionConfigFormInput = z.input<typeof acquisitionConfigSchema>;
export type AcquisitionConfigFormOutput = z.output<typeof acquisitionConfigSchema>;

export type LeadIngestionTargetType =
  | "STANDARD_FIELD"
  | "SYSTEM_FIELD"
  | "CUSTOM_FIELD";

export type LeadIngestionTransformType =
  | "NONE"
  | "TRIM"
  | "LOWERCASE"
  | "UPPERCASE";

export interface LeadIngestionSourceField {
  path: string;
  sampleValue?: unknown;
  detectedType?: string | null;
}

export interface LeadIngestionTargetField {
  targetType: LeadIngestionTargetType;
  fieldKey: string;
  label: string;
  dataType?: string | null;
  required?: boolean | null;
}

export interface LeadIngestionFieldMappingResponse {
  id: string;
  sourcePath: string;
  targetType: LeadIngestionTargetType;
  targetField: string;
  transformType: LeadIngestionTransformType;
  transformConfig?: Record<string, unknown> | null;
  defaultValue?: string | null;
  required?: boolean | null;
  active?: boolean | null;
  displayOrder?: number | null;
  createdAt: string;
  updatedAt: string;
}

export interface LeadIngestionFieldMappingRequest {
  sourcePath: string;
  targetType: LeadIngestionTargetType;
  targetField: string;
  transformType?: LeadIngestionTransformType | null;
  transformConfig?: Record<string, unknown> | null;
  defaultValue?: string | null;
  required?: boolean | null;
  active?: boolean | null;
  displayOrder?: number | null;
}

export interface LeadIngestionValidationError {
  field?: string | null;
  code?: string | null;
  message?: string | null;
}

export interface MappedLeadData {
  standardFields?: Record<string, unknown> | null;
  systemFields?: Record<string, unknown> | null;
  customFields?: Record<string, unknown> | null;
  errors?: string[] | null;
}

export interface ValidatedLeadIngestionData {
  firstName?: string | null;
  lastName?: string | null;
  email?: string | null;
  phone?: string | null;
  company?: string | null;
  sourceValue?: unknown;
  statusValue?: unknown;
  customData?: Record<string, unknown> | null;
  errors?: LeadIngestionValidationError[] | null;
}

export const acquisitionMappingSchema = z.object({
  sourcePath: z
    .string()
    .trim()
    .min(1, { message: "Source field is required" })
    .max(500, { message: "Source path cannot exceed 500 characters" }),
  targetType: z.enum(["STANDARD_FIELD", "SYSTEM_FIELD", "CUSTOM_FIELD"]),
  targetField: z
    .string()
    .trim()
    .min(1, { message: "Target field is required" })
    .max(100, { message: "Target field cannot exceed 100 characters" }),
  transformType: z.enum(["NONE", "TRIM", "LOWERCASE", "UPPERCASE"]),
  transformChain: z.array(z.enum(["TRIM", "LOWERCASE", "UPPERCASE"])).optional(),
  transformPrefix: z.string().max(50).optional(),
  transformSuffix: z.string().max(50).optional(),
  regexPattern: z.string().max(200).optional(),
  regexReplacement: z.string().max(200).optional(),
  defaultValue: z.string().max(255, { message: "Default value is too long" }).optional(),
  required: z.boolean(),
  active: z.boolean(),
  displayOrder: z.number().int().min(0).max(9999),
});

export type AcquisitionMappingFormInput = z.input<typeof acquisitionMappingSchema>;
export type AcquisitionMappingFormOutput = z.output<typeof acquisitionMappingSchema>;

export type LeadIngestionFailureStage =
  | "MAPPING"
  | "VALIDATION"
  | "DEDUPLICATION"
  | "LEAD_CREATION"
  | "UNKNOWN";

export type LeadIngestionEventStatus =
  | "RECEIVED"
  | "PROCESSING"
  | "PROCESSED"
  | "REJECTED"
  | "DUPLICATE"
  | "FAILED";

export const leadIngestionEventStatuses: LeadIngestionEventStatus[] = [
  "RECEIVED",
  "PROCESSING",
  "PROCESSED",
  "REJECTED",
  "DUPLICATE",
  "FAILED",
];

export interface LeadIngestionEventSummaryResponse {
  id: string;
  ingestionConfigId: string;
  status: LeadIngestionEventStatus;
  externalEventId: string | null;
  leadId: string | null;
  errorCode: string | null;
  errorMessage?: string | null;
  userMessage?: string | null;
  retryable?: boolean | null;
  failureStage?: LeadIngestionFailureStage | null;
  attemptCount?: number | null;
  receivedAt: string;
  processedAt: string | null;
}

export interface LeadIngestionEventDetailResponse {
  id: string;
  ingestionConfigId: string;
  externalEventId: string | null;
  idempotencyKey: string | null;
  status: LeadIngestionEventStatus;
  leadId: string | null;
  errorCode: string | null;
  errorMessage: string | null;
  userMessage?: string | null;
  technicalMessage?: string | null;
  retryable?: boolean | null;
  duplicateMatchType?: string | null;
  failureStage?: LeadIngestionFailureStage | null;
  attemptCount?: number | null;
  receivedAt: string;
  processedAt: string | null;
  rawPayload?: Record<string, unknown> | null;
  headers?: Record<string, unknown> | null;
  createdAt: string;
  updatedAt: string;
}

export interface LeadIngestionEventListParams {
  status?: LeadIngestionEventStatus;
  page?: number;
  size?: number;
}

export interface LeadIngestionEventListMeta {
  page: number;
  size: number;
  total: number;
  totalPages: number;
}

export interface CsvColumnSample {
  column: string;
  sampleValue: string | null;
  detectedType: string | null;
}

export interface CsvRowPreview {
  rowNumber: number;
  rawPayload?: Record<string, unknown> | null;
  mapped?: MappedLeadData | null;
  validated?: ValidatedLeadIngestionData | null;
  status?: string | null;
  failureStage?: string | null;
}

export interface CsvImportPreviewResponse {
  columns: string[];
  columnCount: number;
  rowCount: number;
  samples: CsvColumnSample[];
  previewRows: CsvRowPreview[];
}

export interface CsvImportRowResult {
  rowNumber: number;
  status: string;
  failureStage?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
  leadId?: string | null;
  eventId?: string | null;
  rawPayload?: Record<string, unknown> | null;
}

export interface CsvImportResponse {
  ingestionConfigId: string;
  fileName?: string | null;
  totalRows: number;
  created: number;
  duplicate: number;
  rejected: number;
  failed: number;
  rows: CsvImportRowResult[];
}

export interface IntegrationDocumentationHeader {
  name: string;
  value: string;
  required: boolean;
  description?: string | null;
}

export interface IntegrationDocumentationField {
  sourcePath: string;
  targetType: string;
  targetField: string;
  crmLabel: string;
  dataType: string;
  requiredInPayload: boolean;
  mappingRequired: boolean;
  transformType: string;
  description?: string | null;
}

export interface IntegrationDocumentationError {
  status: number;
  code: string;
  message: string;
  cause?: string | null;
}

export type LeadIngestionAutoMappingStatus =
  | "AUTOMATICALLY_MAPPED"
  | "MANUALLY_MAPPED"
  | "UNMATCHED"
  | "AMBIGUOUS"
  | "TYPE_INCOMPATIBLE";

export interface LeadIngestionAutoMappingSuggestion {
  sourcePath: string;
  sourceType?: string | null;
  targetType?: LeadIngestionTargetType | null;
  targetField?: string | null;
  targetLabel?: string | null;
  targetDataType?: string | null;
  status: LeadIngestionAutoMappingStatus;
  reason?: string | null;
  compatibility?: string | null;
  mappingId?: string | null;
  autoApplied?: boolean | null;
}

export interface LeadIngestionAutoMappingResponse {
  configId: string;
  suggestions: LeadIngestionAutoMappingSuggestion[];
  createdCount?: number | null;
  preservedCount?: number | null;
  requiredMissing?: string[] | null;
  activationErrors?: string[] | null;
}

export interface IntegrationDocumentationResponse {
  configId: string;
  integrationName: string;
  sourceType: string;
  endpointPath: string;
  endpointUrl: string;
  method: string;
  contentType: string;
  authentication: string;
  requiredHeaderLines: string[];
  headers: IntegrationDocumentationHeader[];
  requestSchema: Record<string, unknown>;
  fields: IntegrationDocumentationField[];
  requestExample: Record<string, unknown>;
  requestExampleJson: string;
  successStatusCode: number;
  successResponseExample: Record<string, unknown>;
  validationErrorExample: Record<string, unknown>;
  errorResponses: IntegrationDocumentationError[];
  duplicateBehavior: string;
  idempotency: string;
  rateLimit: string;
  retryPolicy: string;
  payloadLimit: string;
  curlExample: string;
  activationReady: boolean;
  validationErrors: string[];
  notes: string[];
}

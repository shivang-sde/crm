import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { useLeadCustomFields } from "@/lib/hooks/leads";
import { LeadResponse } from "@/types/leads";

interface LeadCustomFieldsProps {
  lead: LeadResponse;
}

export function LeadCustomFields({ lead }: LeadCustomFieldsProps) {
  const { data: fieldDefs } = useLeadCustomFields();
  const customData = (lead.customData as Record<string, unknown> | undefined) || {};

  const configuredFields = (fieldDefs || [])
    .filter((field) => field.isActive !== false)
    .slice()
    .sort((a, b) => (a.displayOrder || 0) - (b.displayOrder || 0));

  const configuredKeys = new Set(configuredFields.map((field) => field.fieldKey));
  const legacyKeys = Object.keys(customData).filter(
    (key) => !configuredKeys.has(key)
  );

  if (configuredFields.length === 0 && legacyKeys.length === 0) {
    return null;
  }

  const formatConfiguredValue = (
    fieldType: string | undefined,
    value: unknown
  ): string => {
    if (value === undefined || value === null) return "—";
    if (Array.isArray(value)) {
      return value.length > 0 ? value.map(String).join(", ") : "—";
    }
    if (typeof value === "boolean") {
      return value ? "Yes" : "No";
    }
    if (typeof value === "object") {
      try {
        return JSON.stringify(value);
      } catch {
        return "—";
      }
    }
    const text = String(value);
    return text.trim() === "" ? "—" : text;
  };

  const formatLegacyValue = (value: unknown): string => {
    if (value === undefined || value === null) return "—";
    if (Array.isArray(value)) {
      return value.length > 0 ? value.map(String).join(", ") : "—";
    }
    if (typeof value === "boolean") {
      return value ? "Yes" : "No";
    }
    if (typeof value === "object") {
      try {
        return JSON.stringify(value);
      } catch {
        return "—";
      }
    }
    const text = String(value);
    return text.trim() === "" ? "—" : text;
  };

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-base">Custom Fields</CardTitle>
      </CardHeader>
      <CardContent className="grid grid-cols-1 gap-4 text-sm sm:grid-cols-2">
        {configuredFields.map((field) => {
          const value = customData[field.fieldKey];
          const isTextArea = field.fieldType === "TEXTAREA";
          return (
            <div key={field.id} className="space-y-1">
              <p className="text-muted-foreground">{field.fieldLabel}</p>
              <p
                className={
                  isTextArea ? "whitespace-pre-wrap break-words" : "break-words"
                }
              >
                {formatConfiguredValue(field.fieldType, value)}
              </p>
            </div>
          );
        })}
        {legacyKeys.map((key) => (
          <div key={`legacy-${key}`} className="space-y-1">
            <p className="text-muted-foreground">{key}</p>
            <p className="break-words">{formatLegacyValue(customData[key])}</p>
          </div>
        ))}
      </CardContent>
    </Card>
  );
}
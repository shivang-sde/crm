"use client";

import { useEffect } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";

import {
  acquisitionConfigSchema,
  LeadIngestionConfigResponse,
  selectableAcquisitionTransportTypes,
  type AcquisitionConfigFormInput,
  type AcquisitionConfigFormOutput,
  type LeadIngestionConfigCreateRequest,
  type LeadIngestionTransportType,
} from "@/types/acquisition";

const transportLabels: Record<LeadIngestionTransportType, string> = {
  WEBHOOK: "Webhook (Website / External System)",
  API: "Direct API",
  FORM: "Public Form (legacy)",
  CONNECTOR: "Connector",
  POLLING: "Polling (legacy)",
  IMPORT: "CSV File Import",
};

const transportNotes: Partial<Record<LeadIngestionTransportType, string>> = {
  WEBHOOK: "External systems POST JSON to a unique endpoint. Map each payload shape to CRM lead fields.",
  API: "Direct API for developers. Save the source inactive, add required field mappings, then activate.",
  IMPORT: "Upload a CSV file and map columns to CRM lead fields.",
  FORM: "Public Form is not available for new integrations. Existing configurations remain viewable.",
  POLLING: "Polling is not available for new integrations. Existing configurations remain viewable.",
  CONNECTOR: "Connector is not available.",
};

interface AcquisitionConfigFormProps {
  initialValues?: Partial<LeadIngestionConfigResponse>;
  onSubmit: (values: LeadIngestionConfigCreateRequest) => void;
  submitLabel?: string;
  isSubmitting?: boolean;
}

export function AcquisitionConfigForm({
  initialValues,
  onSubmit,
  submitLabel = "Save",
  isSubmitting = false,
}: AcquisitionConfigFormProps) {
  const getDefaultValues = (): AcquisitionConfigFormInput => {
    const transportType = initialValues?.transportType ?? "WEBHOOK";
    return {
      name: initialValues?.name ?? "",
      transportType,
      active: initialValues?.active ?? (transportType === "API" ? false : true),
    };
  };

  const form = useForm<
    AcquisitionConfigFormInput,
    unknown,
    AcquisitionConfigFormOutput
  >({
    resolver: zodResolver(acquisitionConfigSchema),
    defaultValues: getDefaultValues(),
  });

  useEffect(() => {
    form.reset(getDefaultValues());
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [initialValues]);

  const selectedTransport = form.watch("transportType") as LeadIngestionTransportType;
  const existingLegacyType =
    initialValues?.transportType &&
    !selectableAcquisitionTransportTypes.includes(initialValues.transportType)
      ? initialValues.transportType
      : null;
  const isExistingLegacyType = existingLegacyType !== null;
  const selectableTypes: LeadIngestionTransportType[] = existingLegacyType
    ? [existingLegacyType]
    : selectableAcquisitionTransportTypes;
  const isNewDirectApi = !initialValues && selectedTransport === "API";

  const handleSubmit = (values: AcquisitionConfigFormOutput) => {
    if (!selectableAcquisitionTransportTypes.includes(values.transportType) && !isExistingLegacyType) {
      form.setError("transportType", { message: "This source type is not available for new integrations." });
      return;
    }
    const payload: LeadIngestionConfigCreateRequest = {
      name: values.name.trim(),
      transportType: values.transportType,
      active: values.transportType === "API" && !initialValues ? false : values.active,
      settings: {},
    };

    onSubmit(payload);
  };

  return (
    <form onSubmit={form.handleSubmit(handleSubmit)} className="space-y-5">
      <div className="space-y-2">
        <Label htmlFor="name">Lead Source Name</Label>
        <p className="text-xs text-muted-foreground">e.g. Website Leads, Facebook Lead Ads, Partner</p>

        <Input
          id="name"
          placeholder="Website Leads"
          {...form.register("name")}
        />

        {form.formState.errors.name && (
          <p className="text-sm text-red-500">
            {form.formState.errors.name.message}
          </p>
        )}
      </div>

      <div className="space-y-2">
        <Label>How do leads arrive?</Label>
        <p className="text-xs text-muted-foreground">Where will your leads come from?</p>

        <Select
          value={form.watch("transportType")}
          onValueChange={(value) => {
            const nextType = value as LeadIngestionTransportType;
            form.setValue("transportType", nextType, {
              shouldDirty: true,
              shouldValidate: true,
            });
            if (!initialValues && nextType === "API") {
              form.setValue("active", false, { shouldDirty: true });
            }
          }}
          disabled={isExistingLegacyType}
        >
          <SelectTrigger>
            <SelectValue placeholder="Select transport" />
          </SelectTrigger>

          <SelectContent>
            {selectableTypes.map((value) => (
              <SelectItem key={value} value={value}>
                {transportLabels[value]}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>

        <p className="text-xs text-muted-foreground">
          {transportNotes[selectedTransport] ?? "Choose a supported source type."}
        </p>

        {form.formState.errors.transportType && (
          <p className="text-sm text-red-500">
            {form.formState.errors.transportType.message}
          </p>
        )}
      </div>

      {initialValues?.publicKey && (
        <details className="rounded-md border bg-muted/20 p-3">
          <summary className="cursor-pointer text-sm font-medium">Connection Details (Advanced)</summary>
          <div className="mt-3 space-y-2">
            <Label htmlFor="publicKey">Connection ID</Label>
            <Input id="publicKey" value={initialValues.publicKey} readOnly disabled className="font-mono text-xs" />
            <p className="text-xs text-muted-foreground">
              Used by external systems to send leads. Share this only with your technical team.
            </p>
          </div>
        </details>
      )}

      <div className="flex items-center justify-between rounded-lg border p-3">
        <div>
          <Label htmlFor="active" className={isNewDirectApi ? "text-muted-foreground" : ""}>
            Status
          </Label>
          <p className="text-xs text-muted-foreground">
            {form.watch("active") ? "Connected — receiving leads" : "Inactive — not receiving leads"}
          </p>
        </div>
        <Switch
          id="active"
          checked={form.watch("active")}
          disabled={isNewDirectApi}
          onCheckedChange={(value) =>
            form.setValue("active", value, {
              shouldDirty: true,
            })
          }
        />
      </div>
      {isNewDirectApi && (
        <p className="text-xs text-amber-600">
          Direct API sources start inactive. Add mapping for every required CRM field, then activate the source.
        </p>
      )}
      {!initialValues && !isNewDirectApi && (
        <p className="text-xs text-muted-foreground">
          Next: discover a sample payload → map fields → test preview → activate.
        </p>
      )}

      <div className="flex justify-end">
        <Button type="submit" disabled={isSubmitting}>
          {isSubmitting ? "Saving..." : submitLabel}
        </Button>
      </div>
    </form>
  );
}

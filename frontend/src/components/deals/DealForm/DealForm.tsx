"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { useForm, Controller } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { Loader2, Save } from "lucide-react";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { FieldGroup, Field, FieldLabel, FieldError } from "@/components/ui/field";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";

import { useCreateDeal, useUpdateDeal, useDealStages, useDealCustomFields } from "@/lib/hooks/deals";
import { useDealLineItems } from "@/lib/hooks/deal-line-items";
import { useOfferings } from "@/lib/hooks/offerings";
import { RecordCombobox } from "@/components/common/RecordCombobox";
import { useQuery } from "@tanstack/react-query";
import { userApi } from "@/lib/api/users";
import { useAccount } from "@/lib/hooks/accounts";
import { useContact } from "@/lib/hooks/contacts";

import { DealResponse } from "@/types/deals";
import { DynamicFieldRenderer } from "./DynamicFieldRenderer";
import { dealFormSchema, DealFormData } from "./validation";
import { InitialLineItemsEditor, InitialLineItemDraft, toLineItemRequests } from "./InitialLineItemsEditor";

interface DealFormProps {
  initialData?: DealResponse;
  onSuccess?: (deal: DealResponse) => void;
}

export function DealForm({ initialData, onSuccess }: DealFormProps) {
  const router = useRouter();
  const isEdit = !!initialData;

  const { data: stages, isLoading: stagesLoading } = useDealStages();
  const { data: customFields } = useDealCustomFields();
  const { data: usersData } = useQuery({ queryKey: ["users", "deal-form"], queryFn: () => userApi.getUsers({ page: 0, isActive: true }) });
  const { data: initialAccount } = useAccount(isEdit ? initialData?.accountId || undefined : undefined);
  const { data: initialContact } = useContact(isEdit ? initialData?.contactId || undefined : undefined);
  const { data: offeringsData } = useOfferings({ size: 100 });

  const createMutation = useCreateDeal();
  const updateMutation = useUpdateDeal();
  const { data: lineItemsData } = useDealLineItems(initialData?.id);

  // L3.0-P5: a new Deal's initial lines, submitted in the same request.
  const [lineItemDrafts, setLineItemDrafts] = useState<InitialLineItemDraft[]>([]);
  const [lineItemsError, setLineItemsError] = useState<string | undefined>(undefined);

  const hasSavedLineItems = Boolean(initialData?.id && (lineItemsData?.length ?? 0) > 0);
  const hasDraftLineItems = lineItemDrafts.some((draft) => draft.offeringId);
  const amountManagedByLineItems = (isEdit && hasSavedLineItems) || (!isEdit && hasDraftLineItems);

  const offerings = offeringsData?.data ?? [];

  const form = useForm<DealFormData>({
    resolver: zodResolver(dealFormSchema) as any,
    defaultValues: {
      name: "",
      amount: undefined,
      stageId: "",
      accountId: undefined,
      contactId: undefined,
      ownerUserId: undefined,
      expectedCloseDate: undefined,
      probability: undefined,
      nextStep: "",
      forecastCategory: null,
      dealType: null,
      leadSource: "",
      campaignSource: "",
      closedDate: "",
      wonReason: "",
      lostReason: "",
      customData: {},
    },
  });

  useEffect(() => {
    if (initialData) {
      form.reset({
        name: initialData.name,
        amount: initialData.amount ?? undefined,
        stageId: initialData.stage.id,
        accountId: initialData.accountId ?? undefined,
        contactId: initialData.contactId ?? undefined,
        ownerUserId: initialData.ownerUserId ?? undefined,
        expectedCloseDate: initialData.expectedCloseDate ?? undefined,
        probability: initialData.probability ?? undefined,
        nextStep: initialData.nextStep ?? "",
        forecastCategory: initialData.forecastCategory ?? null,
        dealType: initialData.dealType ?? null,
        leadSource: initialData.leadSource ?? "",
        campaignSource: initialData.campaignSource ?? "",
        closedDate: initialData.closedDate ?? "",
        wonReason: initialData.wonReason ?? "",
        lostReason: initialData.lostReason ?? "",
        customData: (initialData.customData as Record<string, unknown>) || {},
      });
    } else if (stages?.length) {
      // Prefer the tenant's default open stage; never preselect a closed stage.
      const openStages = stages.filter((s) => s.recordCategory === "OPEN");
      const defaultStage = openStages.find((s) => s.isDefault) || openStages[0];
      if (defaultStage && !form.getValues("stageId")) {
        form.setValue("stageId", defaultStage.id);
      }
    }
  }, [initialData, stages, form]);

  const customData = form.watch("customData") || {};
  const isPending = createMutation.isPending || updateMutation.isPending;
  const isDirty = form.formState.isDirty || (!isEdit && lineItemDrafts.length > 0);
  const { errors } = form.formState;

  // Leaves the browser's native unsaved-changes guard in place for reloads and
  // tab closes. In-app route changes are not intercepted here.
  useEffect(() => {
    if (!isDirty || isPending) return;
    const handler = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = "";
    };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [isDirty, isPending]);

  function handleCancel() {
    if (isDirty && !window.confirm("Discard unsaved changes?")) return;
    router.back();
  }

  const selectedStageId = form.watch("stageId");
  const selectedStage = stages?.find((s) => s.id === selectedStageId);
  const isWonStage = selectedStage?.recordCategory === "CLOSED_WON";
  const isLostStage = selectedStage?.recordCategory === "CLOSED_LOST";

  function onSubmit(data: DealFormData) {
    if (isLostStage && (!data.lostReason || !data.lostReason.trim())) {
      form.setError("lostReason", { type: "manual", message: "Lost reason is required for closed-lost stage" });
      return;
    }

    const payload = {
      name: data.name,
      // A line-item total is authoritative. Omit the estimate rather than
      // sending a number the backend will silently replace.
      amount: hasDraftLineItems ? undefined : (data.amount ?? undefined),
      stageId: data.stageId,
      accountId: data.accountId || undefined,
      contactId: data.contactId || undefined,
      ownerUserId: data.ownerUserId || undefined,
      expectedCloseDate: data.expectedCloseDate || undefined,
      probability: data.probability ?? undefined,
      nextStep: data.nextStep || undefined,
      forecastCategory: data.forecastCategory || undefined,
      dealType: data.dealType || undefined,
      leadSource: data.leadSource || undefined,
      campaignSource: data.campaignSource || undefined,
      closedDate: data.closedDate || undefined,
      wonReason: isWonStage ? (data.wonReason || undefined) : undefined,
      lostReason: isLostStage ? (data.lostReason || undefined) : undefined,
      customData: data.customData,
    };

    if (isEdit && initialData) {
      // L3.0-P5: editing never replaces lines. Line mutation stays on the
      // line-item endpoints, so an update cannot silently discard them.
      updateMutation.mutate(
        { id: initialData.id, data: payload },
        { onSuccess: (deal) => onSuccess?.(deal) }
      );
      return;
    }

    const lineItems = toLineItemRequests(lineItemDrafts);
    // A won Deal with no lines is rejected by the backend, because it could never
    // produce entitlements. Catch it here rather than after a round trip.
    if (isWonStage && lineItems.length === 0) {
      setLineItemsError("A deal in a won stage needs at least one line item.");
      return;
    }
    setLineItemsError(undefined);

    createMutation.mutate(
      { ...payload, ...(lineItems.length > 0 ? { lineItems } : {}) },
      { onSuccess: (deal) => onSuccess?.(deal) }
    );
  }

  if (stagesLoading) {
    return (
      <div className="flex justify-center py-12">
        <Loader2 className="h-8 w-8 animate-spin text-muted-foreground" />
      </div>
    );
  }

  return (
    <form onSubmit={form.handleSubmit(onSubmit)} className="space-y-6">
      <section className="space-y-4 rounded-lg border p-4">
        <div>
          <h2 className="text-lg font-semibold">Opportunity</h2>
          <p className="text-muted-foreground text-sm">What is being sold, to whom, and who owns it.</p>
        </div>

        <FieldGroup className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <Field>
            <FieldLabel>Name *</FieldLabel>
            <Input placeholder="Deal name" {...form.register("name")} />
            {errors.name && <FieldError>{errors.name.message}</FieldError>}
          </Field>

          <Field>
            <FieldLabel>Account</FieldLabel>
            <Controller
              control={form.control}
              name="accountId"
              render={({ field }) => (
                <RecordCombobox
                  entityType="ACCOUNT"
                  value={field.value || undefined}
                  onChange={(id) => field.onChange(id ?? "")}
                  fallbackLabel={initialAccount?.name}
                  placeholder="Search account..."
                />
              )}
            />
          </Field>

          <Field>
            <FieldLabel>Contact</FieldLabel>
            <Controller
              control={form.control}
              name="contactId"
              render={({ field }) => (
                <RecordCombobox
                  entityType="CONTACT"
                  value={field.value || undefined}
                  onChange={(id) => field.onChange(id ?? "")}
                  fallbackLabel={
                    initialContact
                      ? [initialContact.firstName, initialContact.lastName].filter(Boolean).join(" ").trim() ||
                        initialContact.email
                      : undefined
                  }
                  placeholder="Search contact..."
                />
              )}
            />
          </Field>

          <Field>
            <FieldLabel>Owner</FieldLabel>
            <Controller
              control={form.control}
              name="ownerUserId"
              render={({ field }) => (
                <Select value={field.value || "none"} onValueChange={(v) => field.onChange(v === "none" ? "" : v)}>
                  <SelectTrigger>
                    <SelectValue placeholder="Assign owner" />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="none">Unassigned</SelectItem>
                    {usersData?.content.map((user) => (
                      <SelectItem key={user.id} value={user.id}>
                        {user.firstName} {user.lastName}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              )}
            />
          </Field>

          <Field>
            <FieldLabel>Expected Close Date</FieldLabel>
            <Input type="date" {...form.register("expectedCloseDate")} />
          </Field>

          <Field>
            <FieldLabel>Deal Type</FieldLabel>
            <Controller
              control={form.control}
              name="dealType"
              render={({ field }) => (
                <Select value={field.value ?? "none"} onValueChange={(v) => field.onChange(v === "none" ? null : v)}>
                  <SelectTrigger>
                    <SelectValue placeholder="Select deal type" />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="none">None</SelectItem>
                    <SelectItem value="NEW_BUSINESS">New Business</SelectItem>
                    <SelectItem value="EXISTING_BUSINESS">Existing Business</SelectItem>
                    <SelectItem value="RENEWAL">Renewal</SelectItem>
                    <SelectItem value="UPSELL">Upsell</SelectItem>
                    <SelectItem value="CROSS_SELL">Cross Sell</SelectItem>
                  </SelectContent>
                </Select>
              )}
            />
          </Field>

          <Field>
            <FieldLabel>Lead Source</FieldLabel>
            <Input placeholder="E.g., Web, Referral" {...form.register("leadSource")} />
          </Field>

          <Field>
            <FieldLabel>Campaign Source</FieldLabel>
            <Input placeholder="E.g., Summer Promo" {...form.register("campaignSource")} />
          </Field>
        </FieldGroup>
      </section>

      <section className="space-y-4 rounded-lg border p-4">
        <div>
          <h2 className="text-lg font-semibold">Products &amp; Services</h2>
          <p className="text-muted-foreground text-sm">
            Offerings define what the customer buys. Line totals become the deal value and the
            entitlement source once the deal is won.
          </p>
        </div>

        <Field>
          <FieldLabel>{amountManagedByLineItems ? "Deal value (calculated)" : "Amount (estimated)"}</FieldLabel>
          <Input
            type="number"
            placeholder="0.00"
            {...form.register("amount")}
            disabled={amountManagedByLineItems}
          />
          <p className="text-muted-foreground text-sm">
            {amountManagedByLineItems
              ? isEdit
                ? "Amount is managed by this deal's line items."
                : "Calculated from the line items below. This estimate is not sent."
              : "Estimate only. If you add line items, their total replaces it."}
          </p>
        </Field>

        {/* L3.0-P5: only for new Deals. Editing lines is owned by the line-item
            endpoints, so this must not appear on an edit form where it would read
            as "replace all lines". */}
        {!isEdit && (
          <InitialLineItemsEditor
            drafts={lineItemDrafts}
            onChange={setLineItemDrafts}
            offerings={offerings}
            required={isWonStage}
            error={lineItemsError}
            disabled={isPending}
          />
        )}
      </section>

      <section className="space-y-4 rounded-lg border p-4">
        <div>
          <h2 className="text-lg font-semibold">Sales Details</h2>
          <p className="text-muted-foreground text-sm">
            Pipeline movement, forecasting and the close outcome.
          </p>
        </div>

        <FieldGroup className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <Field>
            <FieldLabel>Stage *</FieldLabel>
            <Controller
              control={form.control}
              name="stageId"
              render={({ field }) => (
                <Select value={field.value} onValueChange={field.onChange}>
                  <SelectTrigger>
                    <SelectValue placeholder="Select stage" />
                  </SelectTrigger>
                  <SelectContent>
                    {stages?.map((s) => (
                      <SelectItem key={s.id} value={s.id}>
                        {s.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              )}
            />
            {errors.stageId && <FieldError>{errors.stageId.message}</FieldError>}
            {isWonStage && (
              <p className="text-muted-foreground text-sm">
                A won deal requires at least one line item so entitlements can be provisioned.
              </p>
            )}
          </Field>

          <Field>
            <FieldLabel>Probability (%)</FieldLabel>
            <Input type="number" min={0} max={100} {...form.register("probability")} />
          </Field>

          <Field>
            <FieldLabel>Forecast Category</FieldLabel>
            <Controller
              control={form.control}
              name="forecastCategory"
              render={({ field }) => (
                <Select value={field.value ?? "none"} onValueChange={(v) => field.onChange(v === "none" ? null : v)}>
                  <SelectTrigger>
                    <SelectValue placeholder="Select forecast category" />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="none">None</SelectItem>
                    <SelectItem value="PIPELINE">Pipeline</SelectItem>
                    <SelectItem value="BEST_CASE">Best Case</SelectItem>
                    <SelectItem value="COMMIT">Commit</SelectItem>
                    <SelectItem value="CLOSED">Closed</SelectItem>
                    <SelectItem value="OMITTED">Omitted</SelectItem>
                  </SelectContent>
                </Select>
              )}
            />
          </Field>

          <Field>
            <FieldLabel>Next Step</FieldLabel>
            <Input placeholder="E.g., Follow up call" {...form.register("nextStep")} />
          </Field>

          <Field>
            <FieldLabel>Closed Date</FieldLabel>
            <Input type="date" {...form.register("closedDate")} />
          </Field>

          {isWonStage && (
            <Field className="md:col-span-2">
              <FieldLabel>Won Reason</FieldLabel>
              <Input placeholder="Why was this deal won?" {...form.register("wonReason")} />
            </Field>
          )}

          {isLostStage && (
            <Field className="md:col-span-2">
              <FieldLabel>Lost Reason *</FieldLabel>
              <Input placeholder="Why was this deal lost?" {...form.register("lostReason")} />
              {errors.lostReason && <FieldError>{errors.lostReason.message}</FieldError>}
            </Field>
          )}
        </FieldGroup>
      </section>

      {customFields && customFields.length > 0 && (
        <section className="space-y-4 rounded-lg border p-4">
          <h2 className="text-lg font-semibold">Additional Information</h2>
          <DynamicFieldRenderer
            fields={customFields}
            values={customData}
            onChange={(fieldKey, value) => {
              form.setValue("customData", { ...customData, [fieldKey]: value });
            }}
          />
        </section>
      )}

      <div className="flex gap-4">
        <Button type="submit" disabled={isPending}>
          {isPending ? (
            <Loader2 className="mr-2 h-4 w-4 animate-spin" />
          ) : (
            <Save className="mr-2 h-4 w-4" />
          )}
          {isPending ? (isEdit ? "Saving..." : "Creating...") : isEdit ? "Save Changes" : "Create Deal"}
        </Button>
        <Button type="button" variant="outline" onClick={handleCancel}>
          Cancel
        </Button>
      </div>
    </form>
  );
}

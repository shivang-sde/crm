"use client";

import { Plus, Trash2 } from "lucide-react";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { OfferingCombobox, OfferingOption } from "@/components/deals/OfferingCombobox";

import { DealLineItemCreateRequest } from "@/types/deal-line-items";

export interface InitialLineItemDraft {
  offeringId: string;
  quantity: number;
  unitPrice: number;
  discountAmount: number;
  taxAmount: number;
}

export const emptyLineItemDraft: InitialLineItemDraft = {
  offeringId: "",
  quantity: 1,
  unitPrice: 0,
  discountAmount: 0,
  taxAmount: 0,
};

interface InitialLineItemsEditorProps {
  drafts: InitialLineItemDraft[];
  onChange: (drafts: InitialLineItemDraft[]) => void;
  offerings: OfferingOption[];
  required?: boolean;
  error?: string;
  disabled?: boolean;
}

/**
 * L3.0-P5: collects a new Deal's initial line items so they can be submitted with
 * the Deal itself.
 *
 * <p>This exists because a Deal created directly in a won stage cannot be given
 * lines afterwards: a commercially closed Deal rejects line mutations. Submitting
 * them here means the Deal and its coverage are created in one request, and the
 * backend provisions the entitlements in the same transaction.
 *
 * <p>Amount-based money only. There is no discount or tax percentage: the backend
 * models absolute amounts, and sending a percentage was silently discarded.
 */
export function InitialLineItemsEditor({
  drafts,
  onChange,
  offerings,
  required = false,
  error,
  disabled = false,
}: InitialLineItemsEditorProps) {
  const update = (index: number, patch: Partial<InitialLineItemDraft>) => {
    onChange(drafts.map((draft, i) => (i === index ? { ...draft, ...patch } : draft)));
  };

  const add = () => onChange([...drafts, { ...emptyLineItemDraft }]);

  const remove = (index: number) => onChange(drafts.filter((_, i) => i !== index));

  const selectedOfferings = drafts
    .map((draft) => offerings.find((offering) => offering.id === draft.offeringId))
    .filter((offering): offering is OfferingOption => Boolean(offering));

  const hasLines = selectedOfferings.length > 0;
  const currencies = new Set(selectedOfferings.map((offering) => offering.currencyCode ?? ""));
  const mixedCurrencies = currencies.size > 1;
  const total = drafts.reduce(
    (sum, draft) =>
      sum + draft.quantity * draft.unitPrice - draft.discountAmount + draft.taxAmount,
    0
  );

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="font-semibold">Line items{required ? " *" : ""}</h3>
          <p className="text-muted-foreground text-sm">
            {required
              ? "A won deal needs at least one line so its entitlements can be provisioned in the same transaction."
              : "Optional. When present, the deal value is calculated from these lines."}
          </p>
        </div>
        <Button type="button" variant="outline" size="sm" onClick={add} disabled={disabled}>
          <Plus className="mr-2 h-4 w-4" /> Add line
        </Button>
      </div>

      {drafts.length === 0 ? (
        <p className="text-muted-foreground text-sm">No line items.</p>
      ) : (
        drafts.map((draft, index) => {
          const offering = offerings.find((item) => item.id === draft.offeringId);
          return (
            <div key={index} className="grid items-end gap-3 rounded-lg border p-3 md:grid-cols-5">
              <div className="space-y-2 md:col-span-2">
                <Label className="text-xs">Offering</Label>
                <OfferingCombobox
                  offerings={offerings}
                  value={draft.offeringId || undefined}
                  disabled={disabled}
                  onChange={(offeringId) => {
                    const selected = offerings.find((item) => item.id === offeringId);
                    update(index, {
                      offeringId,
                      unitPrice: selected?.defaultPrice ?? 0,
                    });
                  }}
                />
              </div>
              <div className="space-y-2">
                <Label className="text-xs">Quantity</Label>
                <Input
                  type="number"
                  min="0"
                  step="1"
                  value={draft.quantity}
                  disabled={disabled}
                  onChange={(event) => update(index, { quantity: Number(event.target.value) })}
                />
              </div>
              <div className="space-y-2">
                <Label className="text-xs">Unit price</Label>
                <Input
                  type="number"
                  min="0"
                  step="0.01"
                  value={draft.unitPrice}
                  disabled={disabled}
                  onChange={(event) => update(index, { unitPrice: Number(event.target.value) })}
                />
                {offering?.currencyCode && (
                  <p className="text-muted-foreground text-xs">{offering.currencyCode}</p>
                )}
              </div>
              <div className="space-y-2">
                <Label className="text-xs">Discount amount</Label>
                <Input
                  type="number"
                  min="0"
                  step="0.01"
                  value={draft.discountAmount}
                  disabled={disabled}
                  onChange={(event) => update(index, { discountAmount: Number(event.target.value) })}
                />
              </div>
              <div className="space-y-2">
                <Label className="text-xs">Tax amount</Label>
                <Input
                  type="number"
                  min="0"
                  step="0.01"
                  value={draft.taxAmount}
                  disabled={disabled}
                  onChange={(event) => update(index, { taxAmount: Number(event.target.value) })}
                />
              </div>
              <div className="flex items-center justify-between gap-2 md:col-span-5">
                <p className="text-muted-foreground text-xs">
                  Line total:{" "}
                  {(
                    draft.quantity * draft.unitPrice -
                    draft.discountAmount +
                    draft.taxAmount
                  ).toFixed(2)}
                </p>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={() => remove(index)}
                  disabled={disabled}
                >
                  <Trash2 className="mr-2 h-4 w-4" /> Remove line
                </Button>
              </div>
            </div>
          );
        })
      )}

      {hasLines && (
        <div className="flex items-center justify-between border-t pt-3 text-sm">
          <span className="text-muted-foreground">Calculated deal value</span>
          <span className="font-medium">
            {mixedCurrencies
              ? "Mixed currencies — fix before saving"
              : `${currencies.values().next().value ?? ""} ${total.toFixed(2)}`}
          </span>
        </div>
      )}

      {error && <p className="text-destructive text-sm">{error}</p>}
    </div>
  );
}

/**
 * L3.0-P5: turns editor drafts into the request shape, dropping rows the user
 * left half-finished rather than sending an offering-less line the backend would
 * only reject.
 */
export function toLineItemRequests(drafts: InitialLineItemDraft[]): DealLineItemCreateRequest[] {
  return drafts
    .filter((draft) => draft.offeringId)
    .map((draft) => ({
      offeringId: draft.offeringId,
      quantity: draft.quantity,
      unitPrice: draft.unitPrice,
      discountAmount: draft.discountAmount,
      taxAmount: draft.taxAmount,
    }));
}

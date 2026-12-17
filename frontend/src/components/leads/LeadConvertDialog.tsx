"use client";

import { type ComponentProps, useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import {
  InitialLineItemsEditor,
  InitialLineItemDraft,
  toLineItemRequests,
} from "@/components/deals/DealForm/InitialLineItemsEditor";
import { useConvertLead } from "@/lib/hooks/leads";
import { useAccounts } from "@/lib/hooks/accounts";
import { useContacts } from "@/lib/hooks/contacts";
import { useDealStages } from "@/lib/hooks/deals";
import { useOfferings } from "@/lib/hooks/offerings";
import { userApi } from "@/lib/api/users";
import { LeadConvertRequest, LeadResponse } from "@/types/leads";
import { AccountResponse } from "@/types/accounts";
import { ContactResponse } from "@/types/contacts";

interface LeadConvertDialogProps {
  lead: LeadResponse;
  triggerLabel?: string;
  triggerVariant?: ComponentProps<typeof Button>["variant"];
  triggerClassName?: string;
  onSuccess?: () => void;
}

export function LeadConvertDialog({
  lead,
  triggerLabel = "Convert",
  triggerVariant = "outline",
  triggerClassName = "",
  onSuccess,
}: LeadConvertDialogProps) {
  const [open, setOpen] = useState(false);
  const [accountQuery, setAccountQuery] = useState("");
  const [contactQuery, setContactQuery] = useState("");
  const [selectedAccountId, setSelectedAccountId] = useState<string | null>(null);
  const [selectedContactId, setSelectedContactId] = useState<string | null>(null);

  const [createDeal, setCreateDeal] = useState(false);
  const [dealName, setDealName] = useState("");
  const [dealAmount, setDealAmount] = useState("");
  const [stageId, setStageId] = useState("");
  const [ownerUserId, setOwnerUserId] = useState("");
  const [expectedCloseDate, setExpectedCloseDate] = useState("");
  const [leadSource, setLeadSource] = useState("");
  const [description, setDescription] = useState("");
  const [wonReason, setWonReason] = useState("");
  const [lostReason, setLostReason] = useState("");
  const [lineItemDrafts, setLineItemDrafts] = useState<InitialLineItemDraft[]>([]);
  const [dealError, setDealError] = useState<string | undefined>(undefined);

  const convertMutation = useConvertLead();
  const accountsResult = useAccounts({ page: 0, size: 100 });
  const contactsResult = useContacts({ page: 0, size: 100 });
  const { data: stages = [] } = useDealStages();
  const { data: offeringsData } = useOfferings({ size: 100 });
  const { data: usersData } = useQuery({
    queryKey: ["users", "lead-convert"],
    queryFn: () => userApi.getUsers({ page: 0, isActive: true }),
  });

  const offerings = useMemo(() => offeringsData?.data ?? [], [offeringsData]);

  const accountResults = useMemo(() => {
    const accounts = accountsResult.data?.data || [];
    const query = accountQuery.trim().toLowerCase();
    if (!query) {
      return accounts;
    }
    return accounts.filter((account) =>
      [account.name, account.email, account.phone]
        .filter(Boolean)
        .some((field) => field?.toLowerCase().includes(query))
    );
  }, [accountsResult.data, accountQuery]);

  const filteredContactResults = useMemo(() => {
    const contacts = contactsResult.data?.data || [];
    const query = contactQuery.trim().toLowerCase();

    let results = contacts;
    if (selectedAccountId) {
      results = results.filter((contact) => contact.accountId === selectedAccountId);
    }

    if (!query) {
      return results;
    }

    return results.filter((contact) =>
      [contact.firstName, contact.lastName, contact.email, contact.phone]
        .filter(Boolean)
        .some((field) => field?.toLowerCase().includes(query))
    );
  }, [contactsResult.data, contactQuery, selectedAccountId]);

  const selectedAccount = useMemo(
    () => accountResults.find((account) => account.id === selectedAccountId) || null,
    [accountResults, selectedAccountId]
  );

  const selectedContact = useMemo(
    () =>
      (contactsResult.data?.data || []).find((contact) => contact.id === selectedContactId) || null,
    [contactsResult.data, selectedContactId]
  );

  const isSubmitting = convertMutation.isPending;
  const isAccountSearchEmpty = accountQuery.trim().length === 0;
  const isContactSearchEmpty = contactQuery.trim().length === 0;

  const defaultDealName = useMemo(() => {
    const base = lead.company?.trim() || [lead.firstName, lead.lastName].filter(Boolean).join(" ").trim();
    return base ? `${base} Opportunity` : "";
  }, [lead.company, lead.firstName, lead.lastName]);

  const openStages = useMemo(
    () => stages.filter((stage) => stage.recordCategory === "OPEN"),
    [stages]
  );
  const defaultStageId = useMemo(
    () => (openStages.find((stage) => stage.isDefault) ?? openStages[0])?.id ?? "",
    [openStages]
  );

  // The configured default is used until the user picks a stage, which also
  // keeps the form correct when stage data arrives after the dialog opens.
  const effectiveStageId = stageId || defaultStageId;
  const selectedStage = stages.find((stage) => stage.id === effectiveStageId);
  const isWonStage = selectedStage?.recordCategory === "CLOSED_WON";
  const isLostStage = selectedStage?.recordCategory === "CLOSED_LOST";
  const hasLineItems = lineItemDrafts.some((draft) => draft.offeringId);

  const handleOpen = () => {
    setDealName((current) => current || defaultDealName);
    setOwnerUserId((current) => current || lead.ownerUserId || "");
    setLeadSource((current) => current || lead.source?.name || "");
    setOpen(true);
  };

  const resetForm = () => {
    setAccountQuery("");
    setContactQuery("");
    setSelectedAccountId(null);
    setSelectedContactId(null);
    setCreateDeal(false);
    setDealName("");
    setDealAmount("");
    setStageId("");
    setOwnerUserId("");
    setExpectedCloseDate("");
    setLeadSource("");
    setDescription("");
    setWonReason("");
    setLostReason("");
    setLineItemDrafts([]);
    setDealError(undefined);
  };

  const handleConvert = async () => {
    if (createDeal && stages.length === 0) {
      setDealError("No deal stage is configured. Add a stage under Deals > Settings first.");
      return;
    }
    if (createDeal && !effectiveStageId) {
      setDealError("Choose a deal stage.");
      return;
    }

    const lineItems = toLineItemRequests(lineItemDrafts);
    if (createDeal && isWonStage && lineItems.length === 0) {
      setDealError("A deal in a won stage needs at least one line item.");
      return;
    }
    if (createDeal && isLostStage && !lostReason.trim()) {
      setDealError("A lost deal needs a lost reason.");
      return;
    }
    setDealError(undefined);

    const payload: LeadConvertRequest = {
      accountId: selectedAccountId ?? undefined,
      contactId: selectedContactId ?? undefined,
      createDeal: createDeal || undefined,
      deal: createDeal
        ? {
            name: dealName.trim() || defaultDealName || undefined,
            stageId: effectiveStageId || undefined,
            ownerUserId: ownerUserId || lead.ownerUserId || undefined,
            expectedCloseDate: expectedCloseDate || undefined,
            leadSource: leadSource.trim() || lead.source?.name || undefined,
            description: description.trim() || undefined,
            amount:
              lineItems.length > 0
                ? undefined
                : dealAmount.trim() && !Number.isNaN(Number(dealAmount))
                  ? Number(dealAmount)
                  : undefined,
            lineItems: lineItems.length > 0 ? lineItems : undefined,
            wonReason: isWonStage ? wonReason.trim() || undefined : undefined,
            lostReason: isLostStage ? lostReason.trim() || undefined : undefined,
          }
        : undefined,
    };

    await convertMutation.mutateAsync({ id: lead.id, payload });
    setOpen(false);
    resetForm();
    onSuccess?.();
  };

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <Button
        variant={triggerVariant}
        size="sm"
        className={triggerClassName}
        onClick={handleOpen}
      >
        {triggerLabel}
      </Button>
      <DialogContent className="max-h-[90vh] overflow-y-auto sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Convert lead to account/contact</DialogTitle>
          <DialogDescription>
            Reuse existing records or create them from this lead, and optionally create a deal
            through the same workflow as Add Deal.
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-6">
          <section className="space-y-4">
            <div>
              <h3 className="font-semibold">Customer records</h3>
              <p className="text-muted-foreground text-sm">
                Pick an existing account or contact, or leave both blank to create them from the
                lead. An existing contact with the lead&apos;s email is reused automatically.
              </p>
            </div>

            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <Label htmlFor="lead-convert-account">Existing account</Label>
                {selectedAccountId && (
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    onClick={() => {
                      setSelectedAccountId(null);
                      setSelectedContactId(null);
                    }}
                  >
                    Clear
                  </Button>
                )}
              </div>
              <Input
                id="lead-convert-account"
                placeholder="Search accounts by name, email or phone"
                value={accountQuery}
                onChange={(event) => setAccountQuery(event.target.value)}
                disabled={isSubmitting}
              />
              {selectedAccount ? (
                <div className="rounded-md border border-primary/20 bg-primary/5 p-3 text-sm text-foreground">
                  Selected account: <strong>{selectedAccount.name}</strong>
                </div>
              ) : null}
              <div className="max-h-40 space-y-2 overflow-y-auto pr-1">
                {isAccountSearchEmpty && accountsResult.isLoading ? (
                  <p className="text-muted-foreground text-sm">Loading accounts...</p>
                ) : accountsResult.isError ? (
                  <p className="text-destructive text-sm">Unable to fetch accounts.</p>
                ) : accountResults.length ? (
                  accountResults.map((account: AccountResponse) => (
                    <button
                      type="button"
                      key={account.id}
                      className={`flex w-full items-center justify-between rounded-lg border px-3 py-2 text-left text-sm transition hover:border-primary/70 ${
                        selectedAccountId === account.id
                          ? "border-primary bg-primary/10"
                          : "border-border bg-transparent"
                      }`}
                      onClick={() => {
                        setSelectedAccountId(account.id);
                        if (selectedContactId && selectedContact?.accountId !== account.id) {
                          setSelectedContactId(null);
                        }
                      }}
                    >
                      <span>{account.name}</span>
                      <span className="text-muted-foreground text-xs">
                        {account.email || account.phone || "Account"}
                      </span>
                    </button>
                  ))
                ) : (
                  <p className="text-muted-foreground text-sm">
                    No accessible accounts were found. Your role may not have access to existing accounts.
                  </p>
                )}
              </div>
            </div>

            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <Label htmlFor="lead-convert-contact">Existing contact</Label>
                {selectedContactId && (
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    onClick={() => setSelectedContactId(null)}
                  >
                    Clear
                  </Button>
                )}
              </div>
              <Input
                id="lead-convert-contact"
                placeholder="Search contacts by name, email, or phone"
                value={contactQuery}
                onChange={(event) => setContactQuery(event.target.value)}
                disabled={isSubmitting}
              />
              {selectedContact ? (
                <div className="rounded-md border border-primary/20 bg-primary/5 p-3 text-sm text-foreground">
                  Selected contact: <strong>{selectedContact.firstName} {selectedContact.lastName}</strong>
                </div>
              ) : null}
              <div className="max-h-40 space-y-2 overflow-y-auto pr-1">
                {isContactSearchEmpty && contactsResult.isLoading ? (
                  <p className="text-muted-foreground text-sm">Loading contacts...</p>
                ) : contactsResult.isError ? (
                  <p className="text-destructive text-sm">Unable to fetch contacts.</p>
                ) : filteredContactResults.length ? (
                  filteredContactResults.map((contact: ContactResponse) => (
                    <button
                      type="button"
                      key={contact.id}
                      className={`flex w-full items-center justify-between rounded-lg border px-3 py-2 text-left text-sm transition hover:border-primary/70 ${
                        selectedContactId === contact.id
                          ? "border-primary bg-primary/10"
                          : "border-border bg-transparent"
                      }`}
                      onClick={() => {
                        setSelectedContactId(contact.id);
                        setSelectedAccountId(contact.accountId);
                      }}
                    >
                      <span>{contact.firstName} {contact.lastName}</span>
                      <span className="text-muted-foreground text-xs">
                        {contact.email || contact.phone || "Contact"}
                      </span>
                    </button>
                  ))
                ) : (
                  <p className="text-muted-foreground text-sm">
                    No accessible contacts were found. Your role may not have access to existing contacts.
                  </p>
                )}
              </div>
            </div>
          </section>

          <section className="space-y-3 rounded-lg border border-primary/20 bg-primary/5 p-4">
            <label className="flex items-center gap-2 text-sm font-medium text-foreground">
              <input
                type="checkbox"
                className="h-4 w-4 rounded border-border"
                checked={createDeal}
                onChange={(event) => setCreateDeal(event.target.checked)}
                disabled={isSubmitting}
              />
              Also create a deal for this lead
            </label>

            {createDeal && (
              <div className="space-y-4">
                <p className="text-muted-foreground text-sm">
                  Deal customer:{" "}
                  <strong>{selectedAccount?.name ?? lead.company ?? `${lead.firstName} ${lead.lastName ?? ""}`.trim()}</strong>
                  {" / "}
                  <strong>
                    {selectedContact
                      ? `${selectedContact.firstName ?? ""} ${selectedContact.lastName ?? ""}`.trim()
                      : `${lead.firstName} ${lead.lastName ?? ""}`.trim()}
                  </strong>
                </p>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <div className="space-y-1.5 sm:col-span-2">
                    <Label htmlFor="lead-convert-deal-name">Deal name</Label>
                    <Input
                      id="lead-convert-deal-name"
                      placeholder={defaultDealName || "Deal name"}
                      value={dealName}
                      onChange={(event) => setDealName(event.target.value)}
                      disabled={isSubmitting}
                    />
                  </div>

                  <div className="space-y-1.5">
                    <Label>Stage *</Label>
                    <Select value={effectiveStageId} onValueChange={setStageId} disabled={isSubmitting}>
                      <SelectTrigger>
                        <SelectValue placeholder="Select stage" />
                      </SelectTrigger>
                      <SelectContent>
                        {stages.map((stage) => (
                          <SelectItem key={stage.id} value={stage.id}>
                            {stage.name}
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  </div>

                  <div className="space-y-1.5">
                    <Label>Owner</Label>
                    <Select
                      value={ownerUserId || "none"}
                      onValueChange={(value) => setOwnerUserId(value === "none" ? "" : value)}
                      disabled={isSubmitting}
                    >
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
                  </div>

                  <div className="space-y-1.5">
                    <Label htmlFor="lead-convert-deal-amount">
                      {hasLineItems ? "Amount (calculated from lines)" : "Amount (estimated)"}
                    </Label>
                    <Input
                      id="lead-convert-deal-amount"
                      type="number"
                      min="0"
                      step="0.01"
                      placeholder="0.00"
                      value={dealAmount}
                      onChange={(event) => setDealAmount(event.target.value)}
                      disabled={isSubmitting || hasLineItems}
                    />
                  </div>

                  <div className="space-y-1.5">
                    <Label htmlFor="lead-convert-close-date">Expected close date</Label>
                    <Input
                      id="lead-convert-close-date"
                      type="date"
                      value={expectedCloseDate}
                      onChange={(event) => setExpectedCloseDate(event.target.value)}
                      disabled={isSubmitting}
                    />
                  </div>

                  <div className="space-y-1.5">
                    <Label htmlFor="lead-convert-source">Lead source</Label>
                    <Input
                      id="lead-convert-source"
                      placeholder="E.g., Web, Referral"
                      value={leadSource}
                      onChange={(event) => setLeadSource(event.target.value)}
                      disabled={isSubmitting}
                    />
                  </div>

                  {isWonStage && (
                    <div className="space-y-1.5 sm:col-span-2">
                      <Label htmlFor="lead-convert-won-reason">Won reason</Label>
                      <Input
                        id="lead-convert-won-reason"
                        placeholder="Why was this deal won?"
                        value={wonReason}
                        onChange={(event) => setWonReason(event.target.value)}
                        disabled={isSubmitting}
                      />
                    </div>
                  )}

                  {isLostStage && (
                    <div className="space-y-1.5 sm:col-span-2">
                      <Label htmlFor="lead-convert-lost-reason">Lost reason *</Label>
                      <Input
                        id="lead-convert-lost-reason"
                        placeholder="Why was this deal lost?"
                        value={lostReason}
                        onChange={(event) => setLostReason(event.target.value)}
                        disabled={isSubmitting}
                      />
                    </div>
                  )}

                  <div className="space-y-1.5 sm:col-span-2">
                    <Label htmlFor="lead-convert-description">Description</Label>
                    <Textarea
                      id="lead-convert-description"
                      placeholder="Optional context for the deal"
                      value={description}
                      onChange={(event) => setDescription(event.target.value)}
                      disabled={isSubmitting}
                    />
                  </div>
                </div>

                <InitialLineItemsEditor
                  drafts={lineItemDrafts}
                  onChange={setLineItemDrafts}
                  offerings={offerings}
                  required={isWonStage}
                  error={dealError}
                  disabled={isSubmitting}
                />

                <p className="text-muted-foreground text-xs">
                  The deal is linked to the converted account and contact. Line-item totals become
                  the deal value; a won deal requires at least one line and provisions entitlements
                  in the same transaction.
                </p>
              </div>
            )}
          </section>
        </div>

        <DialogFooter>
          <Button variant="outline" size="sm" onClick={() => setOpen(false)} disabled={isSubmitting}>
            Cancel
          </Button>
          <Button size="sm" onClick={handleConvert} disabled={isSubmitting}>
            {isSubmitting ? "Converting..." : "Convert lead"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

"use client";

import { useState } from "react";
import { Check, ChevronsUpDown } from "lucide-react";

import { Button } from "@/components/ui/button";
import {
  Command,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from "@/components/ui/command";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { cn } from "@/lib/utils";

export interface OfferingOption {
  id: string;
  name: string;
  code?: string | null;
  defaultPrice?: number | null;
  currencyCode?: string | null;
}

interface OfferingComboboxProps {
  offerings: OfferingOption[];
  value?: string;
  onChange: (offeringId: string) => void;
  disabled?: boolean;
  placeholder?: string;
}

/** Searchable Offering picker shared by the deal and lead-conversion forms. */
export function OfferingCombobox({
  offerings,
  value,
  onChange,
  disabled,
  placeholder = "Select offering...",
}: OfferingComboboxProps) {
  const [open, setOpen] = useState(false);
  const selected = offerings.find((offering) => offering.id === value);

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button
          type="button"
          variant="outline"
          role="combobox"
          aria-expanded={open}
          className="w-full justify-between font-normal"
          disabled={disabled}
        >
          <span className="truncate">
            {selected
              ? `${selected.name}${selected.code ? ` (${selected.code})` : ""}`
              : placeholder}
          </span>
          <ChevronsUpDown className="ml-2 h-4 w-4 shrink-0 opacity-50" />
        </Button>
      </PopoverTrigger>
      <PopoverContent className="w-[var(--radix-popover-trigger-width)] p-0" align="start">
        <Command>
          <CommandInput placeholder="Search offerings by name or code..." />
          <CommandList>
            <CommandEmpty>No offering found.</CommandEmpty>
            <CommandGroup>
              {offerings.map((offering) => (
                <CommandItem
                  key={offering.id}
                  value={`${offering.name} ${offering.code ?? ""} ${offering.id}`}
                  onSelect={() => {
                    onChange(offering.id);
                    setOpen(false);
                  }}
                >
                  <Check
                    className={cn(
                      "mr-2 h-4 w-4",
                      value === offering.id ? "opacity-100" : "opacity-0"
                    )}
                  />
                  <span className="truncate">{offering.name}</span>
                  {offering.code && (
                    <span className="text-muted-foreground ml-auto text-xs">{offering.code}</span>
                  )}
                </CommandItem>
              ))}
            </CommandGroup>
          </CommandList>
        </Command>
      </PopoverContent>
    </Popover>
  );
}

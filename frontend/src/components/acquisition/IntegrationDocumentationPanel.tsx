"use client";

import { Copy, RefreshCw, ShieldCheck } from "lucide-react";
import { toast } from "sonner";

import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/skeleton";
import { useLeadIngestionDocumentation } from "@/lib/hooks/acquisition";

function copyText(label: string, text: string) {
  navigator.clipboard.writeText(text);
  toast.success(`${label} copied`);
}

function JsonBlock({ value }: { value: unknown }) {
  return (
    <pre className="max-h-80 overflow-auto rounded-md border bg-muted/30 p-3 text-xs">
      {typeof value === "string" ? value : JSON.stringify(value, null, 2)}
    </pre>
  );
}

export function IntegrationDocumentationPanel({ configId }: { configId: string }) {
  const docQ = useLeadIngestionDocumentation(configId);
  const doc = docQ.data;

  if (docQ.isLoading) {
    return (
      <div className="space-y-3">
        <Skeleton className="h-8 w-56" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  if (docQ.isError || !doc) {
    return (
      <Card>
        <CardContent className="pt-6 space-y-2">
          <p className="text-sm font-medium">API documentation is not available for this source.</p>
          <p className="text-xs text-muted-foreground">
            Documentation is generated for Direct API and Webhook integrations after saving their field mappings.
          </p>
          <Button variant="outline" size="sm" onClick={() => docQ.refetch()}>
            Try again
          </Button>
        </CardContent>
      </Card>
    );
  }

  const endpointUrl =
    typeof window !== "undefined"
      ? `${window.location.origin}${doc.endpointPath}`
      : doc.endpointUrl;
  const curlExample = doc.curlExample.replace(doc.endpointUrl, endpointUrl);

  return (
    <div className="space-y-4">
      <Card>
        <CardHeader className="flex flex-row items-start justify-between gap-2">
          <div>
            <CardTitle className="text-base">API Documentation</CardTitle>
            <p className="text-xs text-muted-foreground">
              Generated from the saved configuration and active field mappings.
            </p>
          </div>
          <Button variant="outline" size="sm" onClick={() => docQ.refetch()}>
            <RefreshCw className="mr-1 h-3 w-3" /> Refresh
          </Button>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="grid gap-3 md:grid-cols-2">
            <div>
              <p className="text-xs text-muted-foreground">Integration name</p>
              <p className="font-medium">{doc.integrationName}</p>
            </div>
            <div>
              <p className="text-xs text-muted-foreground">Source type</p>
              <Badge variant="outline">{doc.sourceType}</Badge>
            </div>
            <div>
              <p className="text-xs text-muted-foreground">Endpoint URL</p>
              <div className="flex items-center gap-2">
                <code className="flex-1 truncate rounded-md border bg-muted/30 px-2 py-1 text-xs">
                  {endpointUrl}
                </code>
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() => copyText("Endpoint URL", endpointUrl)}
                >
                  <Copy className="h-3 w-3" />
                </Button>
              </div>
            </div>
            <div>
              <p className="text-xs text-muted-foreground">Method / Content-Type</p>
              <p className="font-medium">
                {doc.method} · {doc.contentType}
              </p>
            </div>
          </div>

          <div>
            <p className="text-xs text-muted-foreground">Authentication</p>
            <p className="text-sm flex items-start gap-2">
              <ShieldCheck className="mt-0.5 h-4 w-4 text-muted-foreground" />
              {doc.authentication}
            </p>
          </div>

          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <p className="text-sm font-medium">Headers</p>
              <Button
                variant="outline"
                size="sm"
                onClick={() => copyText("Required headers", doc.requiredHeaderLines.join("\n"))}
              >
                <Copy className="mr-1 h-3 w-3" /> Copy required headers
              </Button>
            </div>
            <div className="rounded-md border">
              {doc.headers.map((header) => (
                <div key={header.name} className="border-b p-2 last:border-b-0 text-xs">
                  <div className="flex flex-wrap items-center gap-2">
                    <code className="font-semibold">{header.name}</code>
                    <code className="text-muted-foreground">{header.value}</code>
                    {header.required ? (
                      <Badge variant="destructive">Required</Badge>
                    ) : (
                      <Badge variant="outline">Optional</Badge>
                    )}
                  </div>
                  {header.description && (
                    <p className="mt-1 text-muted-foreground">{header.description}</p>
                  )}
                </div>
              ))}
            </div>
          </div>

          {!doc.activationReady && doc.validationErrors.length > 0 && (
            <div className="rounded-md border border-amber-300 bg-amber-50 p-3 text-xs dark:bg-amber-950/20">
              <p className="font-medium text-amber-800 dark:text-amber-300">
                Mapping validation before activation
              </p>
              <ul className="mt-1 list-disc pl-5 text-amber-700 dark:text-amber-400">
                {doc.validationErrors.map((error) => (
                  <li key={error}>{error}</li>
                ))}
              </ul>
            </div>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Request schema</CardTitle>
        </CardHeader>
        <CardContent>
          <JsonBlock value={doc.requestSchema} />
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Field mapping table</CardTitle>
        </CardHeader>
        <CardContent>
          {doc.fields.length === 0 ? (
            <p className="text-xs text-muted-foreground">No active mappings yet.</p>
          ) : (
            <div className="overflow-x-auto rounded-md border">
              <table className="w-full text-xs">
                <thead className="bg-muted/40 text-left">
                  <tr>
                    <th className="p-2">External field / path</th>
                    <th className="p-2">CRM field</th>
                    <th className="p-2">Type</th>
                    <th className="p-2">Required</th>
                    <th className="p-2">Transform</th>
                  </tr>
                </thead>
                <tbody>
                  {doc.fields.map((field) => (
                    <tr key={`${field.targetType}:${field.targetField}`} className="border-t">
                      <td className="p-2 font-mono">{field.sourcePath}</td>
                      <td className="p-2">
                        {field.crmLabel}
                        <span className="ml-1 text-muted-foreground">
                          ({field.targetType}:{field.targetField})
                        </span>
                      </td>
                      <td className="p-2">{field.dataType}</td>
                      <td className="p-2">{field.requiredInPayload ? "Yes" : "No"}</td>
                      <td className="p-2">{field.transformType}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex flex-row items-center justify-between gap-2">
          <CardTitle className="text-base">Request body example</CardTitle>
          <Button
            variant="outline"
            size="sm"
            onClick={() => copyText("JSON request body", doc.requestExampleJson)}
          >
            <Copy className="mr-1 h-3 w-3" /> Copy JSON body
          </Button>
        </CardHeader>
        <CardContent>
          <JsonBlock value={doc.requestExampleJson} />
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex flex-row items-center justify-between gap-2">
          <CardTitle className="text-base">cURL example</CardTitle>
          <Button
            variant="outline"
            size="sm"
            onClick={() => copyText("cURL example", curlExample)}
          >
            <Copy className="mr-1 h-3 w-3" /> Copy cURL
          </Button>
        </CardHeader>
        <CardContent>
          <JsonBlock value={curlExample} />
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Responses</CardTitle>
        </CardHeader>
        <CardContent className="space-y-4">
          <div>
            <p className="text-sm font-medium">
              Success — HTTP {doc.successStatusCode} Accepted
            </p>
            <JsonBlock value={doc.successResponseExample} />
          </div>
          <div>
            <p className="text-sm font-medium">Validation / error example</p>
            <JsonBlock value={doc.validationErrorExample} />
          </div>
          <div className="overflow-x-auto rounded-md border">
            <table className="w-full text-xs">
              <thead className="bg-muted/40 text-left">
                <tr>
                  <th className="p-2">Status</th>
                  <th className="p-2">Code</th>
                  <th className="p-2">Message</th>
                  <th className="p-2">Cause</th>
                </tr>
              </thead>
              <tbody>
                {doc.errorResponses.map((error) => (
                  <tr key={`${error.status}:${error.code}`} className="border-t">
                    <td className="p-2">{error.status}</td>
                    <td className="p-2 font-mono">{error.code}</td>
                    <td className="p-2">{error.message}</td>
                    <td className="p-2">{error.cause}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Duplicate, retry and limits</CardTitle>
        </CardHeader>
        <CardContent className="space-y-2 text-sm">
          <p>
            <span className="font-medium">Duplicate handling:</span> {doc.duplicateBehavior}
          </p>
          <p>
            <span className="font-medium">Idempotency:</span> {doc.idempotency}
          </p>
          <p>
            <span className="font-medium">Retry rules:</span> {doc.retryPolicy}
          </p>
          <p>
            <span className="font-medium">Rate limits:</span> {doc.rateLimit}
          </p>
          <p>
            <span className="font-medium">Payload limits:</span> {doc.payloadLimit}
          </p>
        </CardContent>
      </Card>

      {doc.notes.length > 0 && (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Notes</CardTitle>
          </CardHeader>
          <CardContent>
            <ul className="list-disc pl-5 text-xs text-muted-foreground space-y-1">
              {doc.notes.map((note) => (
                <li key={note}>{note}</li>
              ))}
            </ul>
          </CardContent>
        </Card>
      )}
    </div>
  );
}

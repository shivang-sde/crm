'use client';

import { useRouter, useParams } from 'next/navigation';
import { useMeeting, useCancelMeeting, useRetryConnectSync, useMeetingInvitations, useCreateMeetingInvitation, useRevokeMeetingInvitation } from '@/lib/hooks/meetings';
import { useState } from 'react';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { usePermissions } from '@/lib/hooks/usePermissions';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Spinner } from '@/components/ui/spinner';
import { ArrowLeft, Pencil, Trash2, MapPin, Users } from 'lucide-react';
import { toast } from 'sonner';
import { useDeleteMeeting } from '@/lib/hooks/meetings';
import { useUserLookup } from '@/lib/hooks/useUserLookup';
import {formatDateTime} from '@/lib/utils';
import { connectUrlTarget } from '@/lib/connect/handoff';

/** Open a Connect URL in a new tab, safely. Never leaves the user on a blank tab. */
function openConnectUrl(url: string): void {
  const target = connectUrlTarget(url);
  if (!target) {
    toast.error("Could not open the meeting link.");
    return;
  }
  const newTab = window.open(target, "_blank");
  if (!newTab) {
    toast.error("Popup blocked. Allow popups for this site and try again.");
  }
}

export default function MeetingDetailPage() {
  const router = useRouter();
  const params = useParams<{ id?: string | string[] }>();
  const rawId = params?.id;
  const id = typeof rawId === 'string' ? rawId : rawId?.[0] ?? '';
  const { canEditMeetings, canDeleteMeetings, canInviteMeetings } = usePermissions();
  const { data: meeting, isLoading } = useMeeting(id);
  const deleteMeeting = useDeleteMeeting();
  const cancelMeeting = useCancelMeeting();
  const retrySync = useRetryConnectSync();
  const { data: invitations } = useMeetingInvitations(id, !!canInviteMeetings);
  const createInvitation = useCreateMeetingInvitation();
  const revokeInvitation = useRevokeMeetingInvitation();
  const [guestEmail, setGuestEmail] = useState('');
  const [guestName, setGuestName] = useState('');
  const [internalUserId, setInternalUserId] = useState('');
  const { resolveUserName } = useUserLookup();

  if (isLoading) {
    return (
      <div className="flex items-center justify-center h-64">
        <Spinner />
      </div>
    );
  }

  if (!meeting) {
    return (
      <div className="flex items-center justify-center h-64">
        <p className="text-muted-foreground">Meeting not found</p>
      </div>
    );
  }

  const handleDelete = async () => {
    if (!confirm('Are you sure you want to delete this meeting?')) return;
    try {
      await deleteMeeting.mutateAsync(id);
      toast.success('Meeting deleted successfully');
      router.push('/meetings');
    } catch (error) {
      toast.error('Failed to delete meeting');
    }
  };

  const handleCancel = async () => {
    if (!confirm('Cancel this meeting in Connect and in CRM?')) return;
    try { await cancelMeeting.mutateAsync(id); toast.success('Meeting cancelled'); }
    catch { toast.error('Connect did not cancel this meeting; CRM was not changed'); }
  };
  const handleRetry = async () => {
    try {
      const updated = await retrySync.mutateAsync(id);
      if (updated.integrationStatus === 'SYNC_FAILED') toast.error(updated.integrationError || 'Sync still failing');
      else toast.success('Synced to Connect');
    } catch { toast.error('Retry failed'); }
  };
  const handleInviteGuest = async () => {
    try {
      const inv = await createInvitation.mutateAsync({ id, request: { participantKind: 'guest', email: guestEmail, name: guestName || undefined } });
      toast.success(inv.guestJoinUrl ? 'Guest invitation created' : 'Guest invitation created');
      setGuestEmail(''); setGuestName('');
    } catch { toast.error('Could not create guest invitation'); }
  };
  const handleInviteInternal = async () => {
    try {
      await createInvitation.mutateAsync({ id, request: { participantKind: 'internal', participantSourceUserId: internalUserId } });
      toast.success('Internal invitation created'); setInternalUserId('');
    } catch { toast.error('Could not create internal invitation'); }
  };
  const handleRevoke = async (ref: string) => {
    try { await revokeInvitation.mutateAsync({ id, externalRef: ref }); toast.success('Invitation revoked'); }
    catch { toast.error('Could not revoke invitation'); }
  };

  const statusColors: Record<string, string> = {
    PLANNED: 'bg-blue-100 text-blue-800',
    HELD: 'bg-green-100 text-green-800',
    NOT_HELD: 'bg-yellow-100 text-yellow-800',
    CANCELLED: 'bg-red-100 text-red-800',
  };

  // Attendees are stored as plain strings (emails/identifiers), not objects.
  const attendees = (meeting.attendees ?? [])
    .map((attendee) => (attendee ?? '').trim())
    .filter((attendee) => attendee.length > 0);

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-4">
          <Button variant="outline" size="icon" onClick={() => router.push('/meetings')}>
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <h1 className="text-3xl font-bold tracking-tight">{meeting.subject}</h1>
        </div>
        <div className="flex items-center gap-2">
          {canEditMeetings && meeting.connectJoinUrl && meeting.status !== 'CANCELLED' && (
            <Button onClick={() => {
              const joinUrl = meeting.connectJoinUrl;
              if (!joinUrl) return;
              openConnectUrl(joinUrl);
            }}>
              Join meeting
            </Button>
          )}
          {canEditMeetings && meeting.meetingType === 'VIDEO' && meeting.integrationStatus === 'SYNC_FAILED' && (
            <Button variant="outline" onClick={handleRetry} disabled={retrySync.isPending}>Retry sync</Button>
          )}
          {canEditMeetings && meeting.status === 'PLANNED' && meeting.meetingType === 'VIDEO' && (
            <Button variant="outline" onClick={handleCancel} disabled={cancelMeeting.isPending}>Cancel</Button>
          )}
          {canEditMeetings && (
            <Button variant="outline" onClick={() => router.push(`/meetings/${id}/edit`)}>
              <Pencil className="mr-2 h-4 w-4" />
              Edit
            </Button>
          )}
          {canDeleteMeetings && (
            <Button variant="destructive" onClick={handleDelete} disabled={deleteMeeting.isPending}>
              <Trash2 className="mr-2 h-4 w-4" />
              Delete
            </Button>
          )}
        </div>
      </div>

      <div className="grid grid-cols-1 gap-6 md:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>Meeting Details</CardTitle>
            <CardDescription>Basic information about the meeting</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div>
              <p className="text-sm font-medium text-muted-foreground">Status</p>
              <Badge className={statusColors[meeting.status]}>
                {meeting.status.replace('_', ' ')}
              </Badge>
            </div>
            {meeting.location && (
              <div>
                <p className="text-sm font-medium text-muted-foreground flex items-center gap-2">
                  <MapPin className="h-4 w-4" />
                  Location
                </p>
                <p className="text-sm">{meeting.location}</p>
              </div>
            )}
            {attendees.length > 0 && (
              <div>
                <p className="text-sm font-medium text-muted-foreground flex items-center gap-2">
                  <Users className="h-4 w-4" />
                  Attendees ({attendees.length})
                </p>
                <div className="flex flex-wrap gap-2 mt-2">
                  {attendees.map((attendee, idx) => (
                    <Badge key={`${attendee}-${idx}`} variant="outline">
                      {attendee}
                    </Badge>
                  ))}
                </div>
              </div>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Timing</CardTitle>
            <CardDescription>Meeting schedule</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div>
              <p className="text-sm font-medium text-muted-foreground">Start Time</p>
              <p className="text-sm font-medium">
                {new Date(meeting.startTime).toLocaleString()}
              </p>
            </div>
            <div>
              <p className="text-sm font-medium text-muted-foreground">End Time</p>
              <p className="text-sm font-medium">
                {formatDateTime(meeting.endTime)}
              </p>
            </div>
            {meeting.remindAt && (
              <div>
                <p className="text-sm font-medium text-muted-foreground">Reminder</p>
                <p className="text-sm">{new Date(meeting.remindAt).toLocaleString()}</p>
              </div>
            )}
          </CardContent>
        </Card>
      </div>

      {meeting.description && (
        <Card>
          <CardHeader>
            <CardTitle>Description</CardTitle>
          </CardHeader>
          <CardContent>
            <p className="text-sm whitespace-pre-wrap">{meeting.description}</p>
          </CardContent>
        </Card>
      )}

      {meeting.agenda && (
        <Card>
          <CardHeader>
            <CardTitle>Agenda</CardTitle>
          </CardHeader>
          <CardContent>
            <p className="text-sm whitespace-pre-wrap">{meeting.agenda}</p>
          </CardContent>
        </Card>
      )}

      {canInviteMeetings && meeting.meetingType === 'VIDEO' && meeting.connectMeetingId && (
        <Card>
          <CardHeader><CardTitle>Invitations</CardTitle><CardDescription>Invite guests or team members through Connect. The guest link is shown only here.</CardDescription></CardHeader>
          <CardContent className="space-y-4">
            <div className="grid gap-3 sm:grid-cols-3">
              <div><Label>Guest email</Label><Input value={guestEmail} onChange={(e) => setGuestEmail(e.target.value)} placeholder="name@example.com" /></div>
              <div><Label>Guest name</Label><Input value={guestName} onChange={(e) => setGuestName(e.target.value)} /></div>
              <div className="flex items-end"><Button onClick={handleInviteGuest} disabled={!guestEmail || createInvitation.isPending}>Invite guest</Button></div>
            </div>
            <div className="grid gap-3 sm:grid-cols-2">
              <div><Label>CRM user ID (internal)</Label><Input value={internalUserId} onChange={(e) => setInternalUserId(e.target.value)} placeholder="User UUID" /></div>
              <div className="flex items-end"><Button variant="outline" onClick={handleInviteInternal} disabled={!internalUserId || createInvitation.isPending}>Invite internal user</Button></div>
            </div>
            <div className="space-y-2">
              {(invitations ?? []).map((inv) => (
                <div key={inv.externalInvitationRef} className="flex flex-wrap items-center justify-between gap-2 rounded-md border p-3 text-sm">
                  <div>
                    <p>{inv.participantKind === 'guest' ? (inv.email || inv.name || 'Guest') : (inv.participantSourceUserId || 'Internal')} · {inv.status || 'active'}</p>
                    {inv.guestJoinUrl && inv.status !== 'revoked' && <p className="break-all text-xs text-muted-foreground">{inv.guestJoinUrl}</p>}
                  </div>
                  {inv.status !== 'revoked' && <Button size="sm" variant="outline" onClick={() => handleRevoke(inv.externalInvitationRef)}>Revoke</Button>}
                </div>
              ))}
              {(invitations ?? []).length === 0 && <p className="text-sm text-muted-foreground">No invitations yet.</p>}
            </div>
          </CardContent>
        </Card>
      )}

      <Card>
        <CardHeader>
          <CardTitle>Assignment & Linking</CardTitle>
        </CardHeader>
        <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <p className="text-sm font-medium text-muted-foreground">Assigned To</p>
            <p className="text-sm">
              {meeting.assignedTo ? resolveUserName(meeting.assignedTo) : 'Unassigned'}
            </p>
          </div>
          <div>
            <p className="text-sm font-medium text-muted-foreground">Linked Entity</p>
            <p className="text-sm">
              {meeting.entityName || 'Not linked'}
              {meeting.entityType && !meeting.entityName && (
                <span className="text-xs text-muted-foreground"> ({meeting.entityType})</span>
              )}
            </p>
          </div>
          {/* <div>
            <p className="text-sm font-medium text-muted-foreground">Created By</p>
            <p className="text-sm">{meeting.createdBy.name}</p>
            <p className="text-xs text-muted-foreground">{meeting.createdBy.email}</p>
          </div> */}
          <div>
            <p className="text-sm font-medium text-muted-foreground">Created At</p>
            <p className="text-sm">{new Date(meeting.createdAt).toLocaleString()}</p>
          </div>
        </CardContent>
      </Card>
    </div>
  );
}

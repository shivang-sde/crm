import api from './api';
import type {
  MeetingResponse,
  MeetingCreateRequest,
  MeetingUpdateRequest,
} from '../../types/meetings';
import type { ListResponse } from '../../types/common';

export interface MeetingListParams {
  entityType?: string;
  entityId?: string;
  status?: string;
  assignedToId?: string;
  search?: string;
  page?: number;
  size?: number;
  sort?: string;
}

export interface MeetingInvitation {
  externalInvitationRef: string;
  participantKind?: string;
  participantSourceUserId?: string;
  email?: string;
  name?: string;
  status?: string;
  connectInvitationId?: string;
  guestJoinUrl?: string;
}

export interface MeetingInvitationRequest {
  participantKind?: string;
  participantSourceUserId?: string;
  email?: string;
  name?: string;
}

export const meetingApi = {
  listMeetings: async (params?: MeetingListParams): Promise<ListResponse<MeetingResponse>> => {
    const response = await api.get('/meetings', { params });
    return response.data;
  },

  getMeeting: async (id: string): Promise<MeetingResponse> => {
    const response = await api.get(`/meetings/${id}`);
    return response.data;
  },

  createMeeting: async (request: MeetingCreateRequest): Promise<MeetingResponse> => {
    const response = await api.post('/meetings', request);
    return response.data;
  },

  updateMeeting: async (id: string, request: MeetingUpdateRequest): Promise<MeetingResponse> => {
    const response = await api.put(`/meetings/${id}`, request);
    return response.data;
  },

  deleteMeeting: async (id: string): Promise<void> => {
    await api.delete(`/meetings/${id}`);
  },

  cancelMeeting: async (id: string): Promise<MeetingResponse> => {
    const response = await api.post(`/meetings/${id}/cancel`);
    return response.data;
  },

  retryConnectSync: async (id: string): Promise<MeetingResponse> => {
    const response = await api.post(`/meetings/${id}/connect/retry`);
    return response.data;
  },

  listInvitations: async (id: string): Promise<MeetingInvitation[]> => {
    const response = await api.get(`/meetings/${id}/invitations`);
    return response.data;
  },

  createInvitation: async (id: string, request: MeetingInvitationRequest): Promise<MeetingInvitation> => {
    const response = await api.post(`/meetings/${id}/invitations`, request);
    return response.data;
  },

  revokeInvitation: async (id: string, externalRef: string): Promise<MeetingInvitation> => {
    const response = await api.delete(`/meetings/${id}/invitations/${encodeURIComponent(externalRef)}`);
    return response.data;
  },
};

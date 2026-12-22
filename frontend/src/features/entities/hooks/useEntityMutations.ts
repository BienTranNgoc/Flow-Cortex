import {
  authHeaders,
  createEntity,
  deleteEntity,
  restoreEntityVersion,
  unwrap,
  updateEntity,
  type CreateEntityRequest,
  type UpdateEntityRequest,
} from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { entityKeys, invalidateEntities, invalidateEntity } from '../entitiesApi';

export function useCreateEntity() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateEntityRequest) => unwrap(createEntity(body, authHeaders())),
    onSuccess: (created) => {
      client.setQueryData(entityKeys.item(created.id), created);
      void invalidateEntities(client);
    },
  });
}

export function useUpdateEntity() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: UpdateEntityRequest }) =>
      unwrap(updateEntity(id, body, authHeaders())),
    onSuccess: (updated) => {
      client.setQueryData(entityKeys.item(updated.id), updated);
      void invalidateEntity(client, updated.id);
    },
  });
}

export function useDeleteEntity() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => unwrap(deleteEntity(id, authHeaders())),
    onSuccess: (_result, id) => {
      client.removeQueries({ queryKey: entityKeys.item(id) });
      void invalidateEntities(client);
    },
  });
}

export function useRestoreEntityVersion() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      id,
      version,
      baseVersion,
    }: {
      id: string;
      version: number;
      baseVersion: number;
    }) => unwrap(restoreEntityVersion(id, version, { baseVersion }, authHeaders())),
    onSuccess: (restored) => {
      const { droppedParts: _dropped, ...entity } = restored;
      client.setQueryData(entityKeys.item(restored.id), entity);
      void invalidateEntity(client, restored.id);
    },
  });
}

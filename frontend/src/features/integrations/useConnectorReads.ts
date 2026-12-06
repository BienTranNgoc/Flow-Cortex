import {
  authHeaders,
  listConnectorDirectory,
  listConnectors,
  listHttpConnectors,
  readTelegramConnection,
  unwrap,
} from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { DIRECTORY_KEY, HTTP_KEY, LIST_KEY, TELEGRAM_KEY } from './connectorActions';

/** The catalogue of integrations the server offers, with each one's availability. */
export function useConnectorDirectory() {
  return useQuery({
    queryKey: DIRECTORY_KEY,
    queryFn: () => unwrap(listConnectorDirectory(authHeaders())),
  });
}

/** The member's own connections. */
export function useConnectorList() {
  return useQuery({
    queryKey: LIST_KEY,
    queryFn: () => unwrap(listConnectors(authHeaders())),
  });
}

/** The Telegram bot's chats and default chat; read only while the dialog is open on a live connection. */
export function useTelegramConnection(enabled: boolean) {
  return useQuery({
    queryKey: TELEGRAM_KEY,
    queryFn: () => unwrap(readTelegramConnection(authHeaders())),
    enabled,
  });
}

/** The saved Custom API connections; read when the dialog opens. */
export function useHttpConnections(enabled: boolean) {
  return useQuery({
    queryKey: HTTP_KEY,
    queryFn: () => unwrap(listHttpConnectors(authHeaders())),
    enabled,
  });
}

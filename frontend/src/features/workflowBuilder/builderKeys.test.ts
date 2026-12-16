import { describe, expect, it, vi } from 'vitest';
import { QueryClient, QueryObserver } from '@tanstack/react-query';
import { builderKeys, invalidateWorkflow } from './builderKeys';

describe('builder query keys', () => {
  it('nests every sub-resource under the workflow', () => {
    expect(builderKeys.workflow('w1')).toEqual(['workflows', 'w1']);
    expect(builderKeys.graph('w1')).toEqual(['workflows', 'w1', 'graph']);
    expect(builderKeys.readiness('w1')).toEqual(['workflows', 'w1', 'readiness']);
    expect(builderKeys.diff('w1')).toEqual(['workflows', 'w1', 'diff']);
  });

  it('invalidates both the workflow and the list prefix', async () => {
    const queryClient = new QueryClient();
    const spy = vi.spyOn(queryClient, 'invalidateQueries');

    await invalidateWorkflow(queryClient, 'w1');

    expect(spy).toHaveBeenCalledWith({ queryKey: ['workflows', 'w1'] });
    expect(spy).toHaveBeenCalledWith({ queryKey: ['workflows'] }, { cancelRefetch: false });
  });

  it('reads an active query of the workflow once per write', async () => {
    const queryClient = new QueryClient();
    const read = vi.fn(async () => 'answer');
    const observer = new QueryObserver(queryClient, {
      queryKey: builderKeys.diff('w1'),
      queryFn: read,
    });
    const unsubscribe = observer.subscribe(() => undefined);
    await vi.waitFor(() => expect(observer.getCurrentResult().data).toBe('answer'));

    await invalidateWorkflow(queryClient, 'w1');

    expect(read).toHaveBeenCalledTimes(2);
    unsubscribe();
  });

  it('leaves the cached list untouched by a write', async () => {
    const queryClient = new QueryClient();
    const list = [{ id: 'w1', name: 'Old' }];
    queryClient.setQueryData(['workflows'], list);
    const setData = vi.spyOn(queryClient, 'setQueryData');

    await invalidateWorkflow(queryClient, 'w1');

    expect(setData).not.toHaveBeenCalled();
    expect(queryClient.getQueryData(['workflows'])).toBe(list);
  });
});

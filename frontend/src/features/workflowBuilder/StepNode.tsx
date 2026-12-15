import { Copy } from '@phosphor-icons/react/dist/csr/Copy';
import { Plus } from '@phosphor-icons/react/dist/csr/Plus';
import { Warning } from '@phosphor-icons/react/dist/csr/Warning';
import { Handle, Position, type NodeProps } from '@xyflow/react';
import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { problemKindText } from './builderCanvasModel';
import { useCanvasContext } from './canvasContext';

/** One step on the canvas: a button that selects it, with a badge for what is wrong with it. */
export function StepNode({ id }: Readonly<NodeProps>) {
  const { t } = useTranslation();
  const context = useCanvasContext();
  // A pointer pick never moves the view; only keyboard focus pans the node into it.
  const pointerFocus = useRef(false);
  const info = context.info.get(id);
  if (!info) return null;

  const selected = context.selectedId === id;
  return (
    <div className="wb-node" data-selected={selected || undefined}>
      <Handle
        type="target"
        position={Position.Left}
        className="wb-canvas__handle"
        aria-hidden="true"
      />
      <button
        type="button"
        className="wb-node__button"
        data-node-for={id}
        aria-pressed={selected}
        aria-label={info.label}
        tabIndex={context.tabStopId === id ? 0 : -1}
        onClick={() => context.onSelect(id)}
        onPointerDown={() => {
          pointerFocus.current = true;
        }}
        onFocus={() => {
          context.onActivate(id);
          if (pointerFocus.current) pointerFocus.current = false;
          else context.reveal(id);
        }}
        onBlur={() => {
          pointerFocus.current = false;
        }}
      >
        <span className="wb-node__order">{info.order}</span>
        <span className="wb-node__text">
          <span className="wb-node__name">{info.name}</span>
          <span className="wb-node__type">
            {info.typeLabel}
            {info.remote && (
              <span className="wb-node__remote">{t('workflowBuilder.list.remote')}</span>
            )}
          </span>
        </span>
      </button>
      {info.problems.length > 0 && (
        <span className="wb-node__badge" data-problems={info.problems.length}>
          <Warning size={16} weight="fill" aria-hidden="true" />
          <span>{info.problems.length}</span>
          {info.problems.map((kind, index) => (
            // The same kind can repeat on one step, so the index keeps the keys apart.
            <span key={`${kind}-${index}`} className="visually-hidden">
              {problemKindText(t, kind)}
            </span>
          ))}
        </span>
      )}
      {/* Outside the one tab stop, like Insert: a keyboard owner presses `D` on the node instead. */}
      <button
        type="button"
        className="wb-node__duplicate nodrag"
        tabIndex={-1}
        aria-label={t('workflowBuilder.list.duplicate', { name: info.name })}
        onClick={() => context.onDuplicate(id)}
      >
        <Copy size={16} weight="bold" aria-hidden="true" />
      </button>
      {/* Between this step and the next, or after the last: reached by pointer or by `A` on the node. */}
      <button
        type="button"
        className="wb-node__insert nodrag"
        tabIndex={-1}
        aria-label={t('workflowBuilder.canvas.insertHere', { order: info.order })}
        onClick={() => context.onInsert(info.order + 1)}
      >
        <Plus size={16} weight="bold" aria-hidden="true" />
      </button>
      <Handle
        type="source"
        position={Position.Right}
        className="wb-canvas__handle"
        aria-hidden="true"
      />
    </div>
  );
}

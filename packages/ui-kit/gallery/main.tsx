import { StrictMode, useEffect, useRef, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import {
  Button,
  ButtonLink,
  Card,
  Chip,
  ChipLink,
  Dialog,
  IconButton,
  PageHeader,
  PageLayout,
  Skeleton,
  StateView,
  StatusBadge,
  Tabs,
  Textarea,
} from '../src';
import '../src/styles/tokens.css';
import './gallery.css';

const LONG_NAME = 'Giới thiệu xưởng gốm của mình cho khách ghé thăm lần đầu '.repeat(2).trim();
const VARIANTS = ['primary', 'secondary', 'ghost', 'danger'] as const;
const SIZES = ['sm', 'md', 'lg'] as const;
const TONES = [
  ['neutral', 'Đã từ chối'],
  ['info', 'Đang chạy'],
  ['warning', 'Chờ duyệt'],
  ['success', 'Hoàn tất'],
  ['danger', 'Lỗi'],
] as const;
const TABS = [
  { value: 'popular', label: 'Phổ biến' },
  { value: 'recent', label: 'Gần đây', count: 2 },
  { value: 'shared', label: 'Được chia sẻ', disabled: true },
  { value: 'saved', label: 'Đã lưu' },
];

function Dot() {
  return (
    <svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true">
      <circle cx="8" cy="8" r="6" fill="none" stroke="currentColor" strokeWidth="2" />
    </svg>
  );
}

function Section({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  return (
    <section>
      <h2>{title}</h2>
      {children}
    </section>
  );
}

function Buttons() {
  return (
    <Section title="Button, ButtonLink, IconButton">
      {VARIANTS.map((variant) => (
        <div key={variant} className="gallery__row">
          {SIZES.map((size) => (
            <Button key={size} variant={variant} size={size} iconStart={<Dot />}>
              Duyệt {size}
            </Button>
          ))}
          <Button variant={variant} disabled>
            Tắt
          </Button>
          <Button variant={variant} loading>
            Đang bận
          </Button>
          <Button variant={variant} loading busyLabel="Đang gửi">
            Duyệt và đọc giọng
          </Button>
          <ButtonLink variant={variant} href="#link" iconEnd={<Dot />}>
            Liên kết
          </ButtonLink>
        </div>
      ))}
      <Button block>Rộng hết khung</Button>
      <div className="gallery__row">
        <IconButton label="Về trang chủ" tooltipAlign="start">
          <Dot />
        </IconButton>
        <IconButton label="Nhật ký" variant="secondary">
          <Dot />
        </IconButton>
        <IconButton label="Ghim menu" pressed>
          <Dot />
        </IconButton>
        <IconButton label="Không dùng được" disabled>
          <Dot />
        </IconButton>
      </div>
    </Section>
  );
}

function Marks() {
  const [edited, setEdited] = useState(true);
  return (
    <Section title="StatusBadge, Chip, ChipLink">
      <div className="gallery__row">
        {TONES.map(([tone, text]) => (
          <StatusBadge key={tone} tone={tone} icon={<Dot />} pulse={tone === 'info'}>
            {text}
          </StatusBadge>
        ))}
      </div>
      <div className="gallery__row">
        <Chip selected={!edited} onClick={() => setEdited(false)} count={48}>
          Tất cả
        </Chip>
        <Chip selected={edited} onClick={() => setEdited(true)} count={3}>
          Đã sửa
        </Chip>
        <Chip selected={false} disabled count={0}>
          Quá dài
        </Chip>
        <ChipLink href="#cv" icon={<Dot />}>
          Kiểm tra CV
        </ChipLink>
      </div>
    </Section>
  );
}

function TabSets() {
  const [value, setValue] = useState('popular');
  return (
    <Section title="Tabs">
      {(['line', 'segment'] as const).map((variant) => (
        <Tabs
          key={variant}
          label={`Lọc mẫu, ${variant}`}
          variant={variant}
          items={TABS}
          value={value}
          onChange={setValue}
        >
          Nội dung của tab đang chọn
        </Tabs>
      ))}
    </Section>
  );
}

function Cards() {
  return (
    <Section title="Card, Skeleton">
      <div className="gallery__grid">
        <Card href="#card" title="Lồng tiếng video ngắn" media={<div />}>
          8 bước, khoảng 60 credit
        </Card>
        <Card href="#long" title={LONG_NAME} media={<div />} selected>
          Đang chọn, tên dài
        </Card>
        <Card href="#footer" title="Có nút phụ" footer={<Button size="sm">Lưu</Button>}>
          Nút nằm ngoài liên kết
        </Card>
        <Card title="Không có liên kết" padding="sm">
          Khung nội dung
        </Card>
        <Skeleton shape="card" />
        <Card padding="none">
          <Skeleton shape="row" count={3} />
        </Card>
        <Skeleton shape="text" count={3} />
      </div>
    </Section>
  );
}

function Fields() {
  return (
    <Section title="Textarea">
      <div className="gallery__grid">
        <Textarea label="Câu 1" defaultValue="Mời bạn ghé xưởng gốm nhỏ của mình." autoGrow />
        <Textarea label="Câu 2" placeholder="Nhập bản dịch" hint="30/26 ký tự" />
        <Textarea label="Câu 3" defaultValue="Quá dài" error="Tối đa 52 ký tự" />
        <Textarea label="Câu 4" defaultValue="Chỉ đọc" readOnly />
        <Textarea label="Câu 5" defaultValue="Tắt" disabled />
      </div>
    </Section>
  );
}

function States() {
  return (
    <Section title="StateView">
      <StateView
        kind="empty"
        icon={<Dot />}
        title="Bạn chưa lưu mẫu nào"
        body="Lưu một mẫu để mở lại nhanh."
        action={{ label: 'Xem tất cả mẫu', href: '#templates' }}
      />
      <StateView kind="noMatch" title="Không còn câu nào quá dài" />
      <StateView
        kind="error"
        icon={<Dot />}
        title="Không tải được lượt chạy"
        body="Kiểm tra mạng rồi thử lại."
        action={{ label: 'Thử lại' }}
      />
      <StateView
        kind="error"
        title="Không tải được lượt chạy"
        action={{ label: 'Thử lại', loading: true }}
      />
    </Section>
  );
}

function Dialogs() {
  const [open, setOpen] = useState<'confirm' | 'long' | null>(null);
  const [busy, setBusy] = useState(false);
  const safe = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!busy) return undefined;
    const timer = setTimeout(() => {
      setBusy(false);
      setOpen(null);
    }, 3000);
    return () => clearTimeout(timer);
  }, [busy]);

  const close = () => setOpen(null);
  return (
    <Section title="Dialog">
      <div className="gallery__row">
        <Button onClick={() => setOpen('confirm')}>Từ chối</Button>
        <Button onClick={() => setOpen('long')}>Nội dung dài</Button>
      </div>
      <Dialog
        open={open === 'confirm'}
        onClose={close}
        size="sm"
        busy={busy}
        title="Từ chối bản dịch?"
        description="Lượt chạy sẽ không đọc giọng. Bản sửa của bạn không được gửi đi."
        initialFocus={safe}
        footer={
          <>
            <Button ref={safe} disabled={busy} onClick={close}>
              Quay lại
            </Button>
            <Button
              variant="danger"
              loading={busy}
              busyLabel="Đang gửi"
              onClick={() => setBusy(true)}
            >
              Từ chối
            </Button>
          </>
        }
      />
      <Dialog
        open={open === 'long'}
        onClose={close}
        title={LONG_NAME}
        footer={<Button onClick={close}>Đóng</Button>}
      >
        {Array.from({ length: 40 }, (_, index) => (
          <p key={index}>Dòng {index + 1}</p>
        ))}
      </Dialog>
    </Section>
  );
}

function Headers() {
  return (
    <Section title="PageHeader">
      {(['page', 'compact', 'hero'] as const).map((size) => (
        <PageHeader
          key={size}
          size={size}
          title={size === 'compact' ? LONG_NAME : 'Lượt chạy'}
          lede={size === 'compact' ? undefined : 'Các lượt chạy trong 30 ngày qua'}
          meta={size === 'hero' ? undefined : <StatusBadge tone="warning">Chờ duyệt</StatusBadge>}
          actions={size === 'hero' ? undefined : <Button size="sm">Dừng lượt chạy</Button>}
        />
      ))}
    </Section>
  );
}

function Gallery() {
  const [dark, setDark] = useState(
    () => new URLSearchParams(window.location.search).get('theme') === 'dark',
  );

  useEffect(() => {
    document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  }, [dark]);

  return (
    <PageLayout className="gallery">
      <div className="gallery__row">
        <Button onClick={() => setDark(!dark)}>{dark ? 'Xem nền sáng' : 'Xem nền tối'}</Button>
      </div>
      <Buttons />
      <Marks />
      <TabSets />
      <Cards />
      <Fields />
      <States />
      <Dialogs />
      <Headers />
    </PageLayout>
  );
}

const root = document.getElementById('root');
if (root) {
  createRoot(root).render(
    <StrictMode>
      <Gallery />
    </StrictMode>,
  );
}

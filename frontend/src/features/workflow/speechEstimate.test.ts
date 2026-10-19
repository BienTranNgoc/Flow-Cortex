import {
  breaks,
  estimateSeconds,
  readingVerdict,
  spokenSyllables,
} from './speechEstimate';

/**
 * Scripts read by Edge vi-VN-NamMinhNeural at +0%: text, spoken syllables, pause breaks and the
 * measured speech length in seconds. The model was fitted on the first 29; the last two were
 * measured afterwards as probes near the 15-second limit.
 */
type Measured = readonly [text: string, syllables: number, breaks: number, seconds: number];

const WITHIN_BAND: readonly Measured[] = [
  ['Cần giải nhiệt ngày hè? Thử ngay kem que vị xoài vàng mịn mặt cười dễ thương, ngọt dịu thơm mùi xoài chín. Đặt ngay hôm nay!', 27, 4, 9.28],
  ['Thiết kế siêu nhỏ gọn cùng hiệu năng đỉnh cao! Mac mini tối ưu mượt mà mọi tác vụ đồ họa, giá chỉ từ 24.999.000đ. Mua ngay!', 38, 4, 11.45],
  ['Da khô thiếu sức sống? Serum dưỡng ẩm giúp làn da căng mịn suốt ngày dài. Giá chỉ 299.000đ. Mua ngay hôm nay!', 30, 4, 10.82],
  ['Bình giữ nhiệt năm trăm mi li lít giữ nóng lạnh suốt hai mươi bốn giờ. Nhỏ gọn, tiện mang theo. Đặt hàng ngay!', 24, 4, 8.71],
  ['Giày chạy bộ êm ái, nhẹ như không, nâng niu từng bước chân. Giảm 30% hôm nay. Khám phá ngay!', 23, 5, 8.97],
  ['Tai nghe không dây âm thanh sống động, pin dùng cả ngày. Giá chỉ 1.290.000đ. Mua ngay!', 24, 4, 8.6],
  ['Ba lô chống nước thời trang, nhiều ngăn tiện lợi cho mọi chuyến đi. Mua ngay hôm nay!', 18, 3, 6.22],
  ['Nồi chiên không dầu dung tích 5,5 lít, nấu nhanh, ít dầu mỡ, tốt cho sức khỏe. Giá 1.890.000đ. Đặt ngay!', 30, 6, 10.86],
  ['Áo thun cotton mềm mát, thấm hút mồ hôi, phù hợp mọi hoạt động. Chỉ 159k. Mua ngay!', 24, 5, 8.81],
  ['Đồng hồ thông minh theo dõi sức khỏe, nhắc nhở vận động, pin bảy ngày. Giảm 15%, chỉ còn 2.490.000đ. Mua ngay!', 32, 6, 10.94],
  ['Cà phê rang xay nguyên chất, thơm đậm đà, đánh thức mọi giác quan buổi sáng. Thử ngay hôm nay!', 20, 4, 6.97],
  ['Son môi lì mịn màng, lên màu chuẩn, giữ màu suốt tám tiếng. Giá chỉ 189.000đ. Mua ngay!', 24, 5, 9.04],
  ['Máy lọc không khí loại bỏ bụi mịn, mang lại bầu không khí trong lành cho cả nhà. Giá 3.590.000đ. Đặt ngay!', 29, 4, 9.71],
  ['Gối cao su non ôm trọn đầu và cổ, cho giấc ngủ sâu và êm. Mua ngay hôm nay!', 19, 3, 6.61],
  ['Điện thoại camera sắc nét, màn hình lớn, chơi game mượt mà. Giá chỉ từ 7.990.000đ. Mua ngay!', 28, 5, 9.54],
  ['Nước ép trái cây tươi mát, không đường, giàu vitamin. Mua hai tặng một. Đặt ngay!', 18, 5, 7.85],
  ['Kính râm phân cực chống tia UV, phong cách trẻ trung, nổi bật mọi lúc. Chỉ 350k. Mua ngay!', 23, 5, 8.79],
  ['Bàn phím cơ gõ êm, đèn nền rực rỡ, bền bỉ cho game thủ. Giá 1.150.000đ. Mua ngay!', 26, 5, 9.31],
  ['Quạt cầm tay mini sạc pin, gió mạnh, êm ái, mang theo mọi nơi. Chỉ 99.000đ. Đặt ngay!', 23, 6, 9.18],
  ['Sữa rửa mặt dịu nhẹ làm sạch sâu, không khô căng, phù hợp mọi loại da. Mua ngay hôm nay!', 20, 4, 7.3],
  ['Laptop mỏng nhẹ chỉ 1,2 ký, pin mười hai giờ, làm việc mọi lúc mọi nơi. Giá 18.490.000đ. Mua ngay!', 31, 5, 10.43],
  ['Bánh quy bơ giòn tan, thơm lừng, ngon khó cưỡng. Giảm 20% tuần này. Thử ngay!', 19, 5, 8.14],
  ['Xe đạp gấp gọn nhẹ, đi phố tiện lợi, cất gọn trong cốp xe. Giá 4.200.000đ. Đặt ngay hôm nay!', 25, 5, 9.45],
  ['Máy hút bụi không dây lực hút mạnh, dọn sạch mọi ngóc ngách chỉ trong vài phút. Giảm 25%, chỉ còn 2.990.000đ. Mua ngay!', 35, 5, 11.07],
  ['Nóng quá? Mát ngay! Kem xoài, ngọt dịu, thơm lừng, mặt cười dễ thương. Giải nhiệt cực đã. Đặt ngay, giao liền, giá tốt!', 24, 10, 12.47],
  ['Mệt mỏi? Căng thẳng? Trà thảo mộc, thơm nhẹ, ấm áp, thư giãn. Ngủ ngon, khỏe khoắn. Thử ngay, mua liền tay!', 22, 10, 12.38],
  ['Đẹp! Bền! Rẻ! Dép quai ngang êm chân, chống trơn, nhiều màu, hợp mọi tuổi. Chỉ 79k. Mua ngay, kẻo lỡ!', 24, 10, 13.41],
  ['Sáng sớm, trưa nắng, chiều mưa, tối mát. Ô gấp gọn, chống tia UV, siêu nhẹ, siêu bền. Mua ngay!', 20, 9, 10.07],
  ['Ngon! Giòn! Thơm! Hạt điều rang muối, béo bùi, chắc hạt, đậm vị. Ăn là nghiền. Đặt ngay, ship liền!', 20, 10, 12.24],
  ['Đẹp! Bền! Rẻ! Dép quai ngang êm chân, chống trơn, nhiều màu, hợp mọi tuổi, đi biển, đi phố đều hợp. Chỉ 79k. Mua ngay, kẻo lỡ!', 30, 12, 15.21],
];

/** The one measured script the model over-estimates by more than a second. */
const OVER_ESTIMATED: Measured =
  ['Nồi chiên không dầu dung tích 5,5 lít, nấu nhanh, ít dầu mỡ, tốt cho sức khỏe cả nhà, dễ vệ sinh, tiết kiệm điện. Giá 1.890.000đ. Đặt ngay hôm nay!', 40, 8, 13.38];

const MEASURED: readonly Measured[] = [...WITHIN_BAND, OVER_ESTIMATED];

function scriptContaining(fragment: string): string {
  const rows = MEASURED.filter(([text]) => text.includes(fragment));
  if (rows.length !== 1) throw new Error(`Expected one measured script with "${fragment}"`);
  return rows[0]?.[0] ?? '';
}

/** How far an estimate may sit from the measured length: −1.2 s under, +1.0 s over. */
const MAX_UNDER = 1.2;
const MAX_OVER = 1.0;

describe('spokenSyllables', () => {
  it.each([
    ['24.999.000đ', 11],
    ['1.290.000đ', 8],
    ['2026', 7],
    ['5,5', 3],
    ['30%', 4],
    ['159k', 6],
    ['79k', 4],
  ])('reads %s as %i spoken syllables', (text, expected) => {
    expect(spokenSyllables(text)).toBe(expected);
  });

  it('counts Vietnamese vowel groups, whatever their diacritics or case', () => {
    expect(spokenSyllables('Mua ngay hôm nay!')).toBe(4);
    expect(spokenSyllables('ĐẸP KHỎE')).toBe(2);
  });

  it('reads an amount in đồng spelled with any of its suffixes', () => {
    expect(spokenSyllables('100VNĐ')).toBe(3);
    expect(spokenSyllables('100vnd')).toBe(3);
    expect(spokenSyllables('100₫')).toBe(3);
    expect(spokenSyllables('2tr')).toBe(2);
  });

  it('reads zero, a zero tens digit and an empty text', () => {
    expect(spokenSyllables('0')).toBe(1);
    expect(spokenSyllables('105')).toBe(4);
    expect(spokenSyllables('   ')).toBe(0);
  });
});

describe('breaks', () => {
  it('ignores the dots that group the digits of a price', () => {
    expect(breaks('24.999.000')).toBe(0);
  });

  it('counts a punctuation mark followed by a space or the end of the text', () => {
    expect(breaks('Đẹp! Bền, rẻ; nhanh: gọn? Mua ngay.')).toBe(6);
  });
});

describe('estimateSeconds', () => {
  it.each(MEASURED.map(([text, syllables, pauses]) => [text.slice(0, 40), text, syllables, pauses]))(
    'counts the syllables and breaks of "%s…"',
    (_, text, syllables, pauses) => {
      expect(spokenSyllables(text)).toBe(syllables);
      expect(breaks(text)).toBe(pauses);
    },
  );

  it.each(WITHIN_BAND.map(([text, , , measured]) => [text.slice(0, 40), text, measured]))(
    'lands within the measured band for "%s…"',
    (_, text, measured) => {
      const residual = estimateSeconds(text) - measured;
      expect(residual).toBeGreaterThanOrEqual(-MAX_UNDER);
      expect(residual).toBeLessThanOrEqual(MAX_OVER);
    },
  );

  it('over-estimates the long air-fryer script by 1.3 s, the safe direction', () => {
    const [text, , , measured] = OVER_ESTIMATED;
    expect(estimateSeconds(text)).toBeCloseTo(14.672, 3);
    expect(estimateSeconds(text) - measured).toBeCloseTo(1.29, 2);
  });
});

describe('readingVerdict', () => {
  it('has nothing to say about an empty script', () => {
    expect(readingVerdict('  ')).toBeUndefined();
  });

  it('fits a script read within 10 seconds', () => {
    const verdict = readingVerdict(scriptContaining('Cần giải nhiệt'));
    expect(verdict?.kind).toBe('fits');
    expect(verdict?.seconds).toBeCloseTo(8.99, 3);
  });

  it('slows the video for a script read in more than 10 seconds', () => {
    const verdict = readingVerdict(scriptContaining('Mac mini'));
    expect(verdict?.kind).toBe('slower');
    expect(verdict?.seconds).toBeCloseTo(11.388, 3);
  });

  it('warns once the estimate plus its worst under-estimate passes 15 seconds', () => {
    expect(readingVerdict(scriptContaining('hợp mọi tuổi. Chỉ 79k'))?.kind).toBe('slower');
    expect(readingVerdict(scriptContaining('đi biển, đi phố'))?.kind).toBe('tooLong');
    expect(readingVerdict(OVER_ESTIMATED[0])?.kind).toBe('tooLong');
  });
});

import { describe, expect, it } from 'vitest';
import { formatMoney, fromMinor, parseAmount, toMinor } from './money';

describe('money', () => {
  it('formats INR with lakh grouping and USD with US grouping', () => {
    expect(formatMoney(125000.5, 'INR')).toBe('₹1,25,000.50');
    expect(formatMoney(10000000, 'INR')).toBe('₹1,00,00,000.00');
    expect(formatMoney(1234567.5, 'USD')).toBe('$1,234,567.50');
  });

  it('keeps amounts as exact minor units without float arithmetic', () => {
    expect(toMinor(0.1)).toBe(10n);
    expect(toMinor('1250.5')).toBe(125050n);
    expect(toMinor(1250)).toBe(125000n);
    expect(fromMinor(125050n)).toBe('1250.50');
    expect(fromMinor(-5n)).toBe('-0.05');
  });

  it('validates typed amounts', () => {
    expect(parseAmount('12.50')).toBe('12.50');
    expect(parseAmount(' 7 ')).toBe('7');
    expect(parseAmount('1,000')).toBeNull();
    expect(parseAmount('1.234')).toBeNull();
    expect(parseAmount('-3')).toBeNull();
    expect(parseAmount('')).toBeNull();
  });
});

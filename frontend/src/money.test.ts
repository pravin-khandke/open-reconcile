import { describe, expect, it } from 'vitest';
import { formatMoney, fromMinor, parseAmount, toMinor } from './money';

describe('money', () => {
  it('formats INR with lakh grouping and USD with US grouping', () => {
    expect(formatMoney(125000.5, 'INR')).toBe('₹1,25,000.50');
    expect(formatMoney(10000000, 'INR')).toBe('₹1,00,00,000.00');
    expect(formatMoney(1234567.5, 'USD')).toBe('$1,234,567.50');
  });

  it('keeps amounts as exact units of 0.0001 without float arithmetic', () => {
    expect(toMinor(0.1)).toBe(1000n);
    expect(toMinor('1250.5')).toBe(12505000n);
    expect(toMinor(1250)).toBe(12500000n);
    expect(toMinor('0.0001')).toBe(1n);
    expect(fromMinor(12505000n)).toBe('1250.50');
    expect(fromMinor(1n)).toBe('0.0001');
    expect(fromMinor(-500n)).toBe('-0.05');
  });

  it('keeps a four decimal difference exact', () => {
    expect(toMinor('99.9999')).toBe(999999n);
    expect(toMinor('100') - toMinor('99.9999')).toBe(1n);
    expect(formatMoney('1.234', 'KWD')).toBe('KWD 1.234');
  });

  it('validates typed amounts', () => {
    expect(parseAmount('12.50')).toBe('12.50');
    expect(parseAmount(' 7 ')).toBe('7');
    expect(parseAmount('1.234')).toBe('1.234');
    expect(parseAmount('1.2345')).toBe('1.2345');
    expect(parseAmount('1,000')).toBeNull();
    expect(parseAmount('1.23456')).toBeNull();
    expect(parseAmount('-3')).toBeNull();
    expect(parseAmount('')).toBeNull();
  });
});

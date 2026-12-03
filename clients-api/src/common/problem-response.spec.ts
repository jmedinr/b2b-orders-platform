import { safeInstance } from './problem-response';

describe('safeInstance', () => {
  it('keeps a plain path and drops the query string', () => {
    expect(safeInstance('/clients/CLI-1?a=b')).toBe('/clients/CLI-1');
  });

  it('encodes raw unsafe characters but leaves existing escapes alone', () => {
    expect(safeInstance('/clients/<a b>"\u00e9%3C')).toBe(
      '/clients/%3Ca%20b%3E%22%C3%A9%3C',
    );
  });

  it('encodes control characters', () => {
    expect(safeInstance('/x\n\r\t')).toBe('/x%0A%0D%09');
  });
});

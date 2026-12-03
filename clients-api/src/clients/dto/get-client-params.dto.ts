import { ApiProperty } from '@nestjs/swagger';
import { Matches, MaxLength, MinLength } from 'class-validator';

export const CLIENT_ID_MIN_LENGTH = 1;
export const CLIENT_ID_MAX_LENGTH = 64;
/**
 * Lenient on purpose (charset and length only): a strict format would turn future valid ids into 400s, which
 * consumers treat as a definitive technical error.
 */
export const CLIENT_ID_PATTERN = /^[A-Za-z0-9_-]+$/;

export class GetClientParamsDto {
  @ApiProperty({
    description:
      'Validation is intentionally lenient (charset and length only). A strict format would turn future valid ids into 400s, which consumers treat as a definitive technical error.',
    minLength: CLIENT_ID_MIN_LENGTH,
    maxLength: CLIENT_ID_MAX_LENGTH,
    pattern: CLIENT_ID_PATTERN.source,
    example: 'CLI-99821',
  })
  @MinLength(CLIENT_ID_MIN_LENGTH)
  @MaxLength(CLIENT_ID_MAX_LENGTH)
  @Matches(CLIENT_ID_PATTERN)
  clientId!: string;
}

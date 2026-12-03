import { ApiProperty } from '@nestjs/swagger';
import { Matches, MaxLength, MinLength } from 'class-validator';

export const CLIENT_ID_MIN_LENGTH = 1;
export const CLIENT_ID_MAX_LENGTH = 64;
/**
 * Lenient on purpose (charset and length only): a strict format would turn future valid ids into 400s, which
 * consumers treat as a definitive technical error.
 */
export const CLIENT_ID_PATTERN = /^[A-Za-z0-9_-]+$/;

/**
 * Messages describe the rule, never the rejected value: it is client input and could carry anything.
 */
export class GetClientParamsDto {
  @ApiProperty({
    description:
      'Validation is intentionally lenient (charset and length only). A strict format would turn future valid ids into 400s, which consumers treat as a definitive technical error.',
    minLength: CLIENT_ID_MIN_LENGTH,
    maxLength: CLIENT_ID_MAX_LENGTH,
    pattern: CLIENT_ID_PATTERN.source,
    example: 'CLI-99821',
  })
  @MinLength(CLIENT_ID_MIN_LENGTH, {
    message: `clientId must be at least ${CLIENT_ID_MIN_LENGTH} character long`,
  })
  @MaxLength(CLIENT_ID_MAX_LENGTH, {
    message: `clientId must be at most ${CLIENT_ID_MAX_LENGTH} characters long`,
  })
  @Matches(CLIENT_ID_PATTERN, {
    message: 'clientId may only contain letters, digits, hyphen and underscore',
  })
  clientId!: string;
}

// A literal on purpose: the example is documentation, and deriving it from the seed would make the controller
// depend (transitively) on the data it must not know about (RNF-08).
export const CLIENT_EXAMPLE = {
  clientId: 'CLI-99821',
  name: 'Distribuidora Central',
  status: 'ACTIVE',
  segment: 'WHOLESALE',
  taxRegime: 'GENERAL',
  market: 'MX',
};

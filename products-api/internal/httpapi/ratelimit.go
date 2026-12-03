package httpapi

import (
	"net/http"
	"strconv"
	"sync"
	"time"
)

const retryAfterRateLimited = 1 // seconds: the bucket refills continuously, so one second always frees a token

// tokenBucket is a global per-instance limiter: perSecond tokens refill continuously, up to a burst of perSecond.
type tokenBucket struct {
	mu        sync.Mutex
	perSecond float64
	tokens    float64
	last      time.Time
	now       func() time.Time
}

func newTokenBucket(perSecond int, now func() time.Time) *tokenBucket {
	return &tokenBucket{perSecond: float64(perSecond), tokens: float64(perSecond), last: now(), now: now}
}

func (b *tokenBucket) allow() bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	t := b.now()
	b.tokens = min(b.perSecond, b.tokens+t.Sub(b.last).Seconds()*b.perSecond)
	b.last = t
	if b.tokens < 1 {
		return false
	}
	b.tokens--
	return true
}

// withRateLimit answers 429 RATE_LIMITED with Retry-After once the instance exceeds its rate. The liveness
// endpoint is exempt so an overloaded service is not also reported dead by its healthcheck.
func withRateLimit(bucket *tokenBucket, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == HealthPath || bucket.allow() {
			next.ServeHTTP(w, r)
			return
		}
		writeProblem(w, r, newProblem(CodeRateLimited, detailRateLimited).
			withHeader(headerRetryAfter, strconv.Itoa(retryAfterRateLimited)))
	})
}

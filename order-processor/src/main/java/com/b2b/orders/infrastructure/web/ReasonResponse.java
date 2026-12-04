package com.b2b.orders.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ReasonResponse(String code, String detail, List<String> productIds) {}

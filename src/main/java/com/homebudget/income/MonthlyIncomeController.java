package com.homebudget.income;

import com.homebudget.income.dto.IncomeRequest;
import com.homebudget.income.dto.IncomeResponse;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.YearMonth;

@RestController
@RequestMapping("/income")
public class MonthlyIncomeController {

    private final MonthlyIncomeService service;

    public MonthlyIncomeController(MonthlyIncomeService service) {
        this.service = service;
    }

    @GetMapping
    public IncomeResponse get(@RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return service.get(month);
    }

    @PutMapping
    public IncomeResponse save(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestBody @Valid IncomeRequest request
    ) {
        return service.save(month, request.amount());
    }
}

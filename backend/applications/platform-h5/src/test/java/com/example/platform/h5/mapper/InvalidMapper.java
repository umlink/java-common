package com.example.platform.h5.mapper;

import com.example.platform.h5.service.Calculation;

/** Deliberately reversed dependency for the architecture test. */
public interface InvalidMapper {
    Calculation useCase();
}

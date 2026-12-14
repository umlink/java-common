package com.example.platform.admin.transactiondemo;

import com.example.platform.transactiondemo.TransactionDemoModule;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(TransactionDemoModule.PROFILE)
@Import(TransactionDemoModule.class)
class TransactionDemoConfig {}

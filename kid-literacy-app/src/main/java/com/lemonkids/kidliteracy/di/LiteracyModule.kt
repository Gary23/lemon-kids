package com.lemonkids.kidliteracy.di

import com.lemonkids.kidliteracy.feature.reading.CloudLiteracyPracticeProgressRemoteDataSource
import com.lemonkids.kidliteracy.feature.reading.LiteracyPracticeProgressRemoteDataSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class LiteracyModule {
    @Binds
    abstract fun bindPracticeProgressRemoteDataSource(
        impl: CloudLiteracyPracticeProgressRemoteDataSource
    ): LiteracyPracticeProgressRemoteDataSource
}

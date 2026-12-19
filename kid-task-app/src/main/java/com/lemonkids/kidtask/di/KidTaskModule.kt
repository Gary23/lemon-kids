package com.lemonkids.kidtask.di

import com.lemonkids.kidtask.util.TaskTtsGateway
import com.lemonkids.kidtask.util.TaskTtsRemoteDataSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
class KidTaskModule {
    @Provides
    @Singleton
    fun provideTaskTtsGateway(impl: TaskTtsRemoteDataSource): TaskTtsGateway = impl
}

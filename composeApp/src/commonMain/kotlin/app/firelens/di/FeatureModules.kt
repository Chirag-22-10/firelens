package app.firelens.di

import app.firelens.feature.alerts.AlertEngine
import app.firelens.feature.alerts.AlertsViewModel
import app.firelens.feature.analytics.AnalyticsApi
import app.firelens.feature.analytics.AnalyticsRepository
import app.firelens.feature.analytics.AnalyticsViewModel
import app.firelens.feature.connections.ConnectionsViewModel
import app.firelens.feature.crashlytics.BigQueryApi
import app.firelens.feature.crashlytics.CrashesViewModel
import app.firelens.feature.crashlytics.CrashlyticsRepository
import app.firelens.feature.crashlytics.IssueDetailViewModel
import app.firelens.feature.dashboard.DashboardViewModel
import app.firelens.feature.more.MoreViewModel
import app.firelens.feature.projects.ProjectsViewModel
import app.firelens.feature.releases.ReleaseRepository
import app.firelens.feature.releases.ReleasesViewModel
import app.firelens.feature.remoteconfig.RemoteConfigStore
import app.firelens.feature.settings.AccountViewModel
import app.firelens.feature.settings.SettingsViewModel
import app.firelens.feature.usage.UsageRepository
import app.firelens.feature.usage.UsageViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val featureModules: List<Module> = listOf(
    module {
        single { AnalyticsApi(get()) }
        single { AnalyticsRepository(get(), get(), get(), get()) }
        single { BigQueryApi(get()) }
        single { CrashlyticsRepository(get(), get(), get()) }
        single { ReleaseRepository(get(), get()) }
        single { UsageRepository(get(), get()) }
        single { AlertEngine(get(), get(), get()) }
        single { RemoteConfigStore(get(), get(), get(), get<AppScope>().scope) }

        viewModel { ConnectionsViewModel(get(), get(), get(), get(), get()) }
        viewModel { ProjectsViewModel(get()) }
        viewModel { DashboardViewModel(get(), get(), get(), get(), get(), get(), get()) }
        viewModel { CrashesViewModel(get(), get()) }
        viewModel { IssueDetailViewModel(get(), get()) }
        viewModel { ReleasesViewModel(get(), get()) }
        viewModel { AnalyticsViewModel(get(), get()) }
        viewModel { UsageViewModel(get(), get(), get(), get()) }
        viewModel { AlertsViewModel(get(), get()) }
        viewModel { MoreViewModel(get(), get(), get()) }
        viewModel { SettingsViewModel(get(), get(), get(), get(), get(), get()) }
        viewModel { AccountViewModel(get(), get()) }
    },
)

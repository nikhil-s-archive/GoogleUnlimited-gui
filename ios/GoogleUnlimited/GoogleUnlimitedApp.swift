import BackgroundTasks
import SwiftUI

@main
struct GoogleUnlimitedApp: App {
    @StateObject private var manager = BackupManager()

    init() {
        registerBackgroundTasks()
    }

    var body: some Scene {
        WindowGroup {
            RootView(manager: manager)
                .preferredColorScheme(.dark)
        }
    }

    private func registerBackgroundTasks() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: BackupManager.refreshTaskId, using: nil) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            Task { @MainActor in
                let mgr = BackupManager()
                refreshTask.expirationHandler = {
                    Task { @MainActor in mgr.stopBackup() }
                }
                mgr.startBackupNow(force: false, fromAutoTrigger: true)
                refreshTask.setTaskCompleted(success: true)
                mgr.scheduleBackgroundTasks()
            }
        }

        BGTaskScheduler.shared.register(forTaskWithIdentifier: BackupManager.processingTaskId, using: nil) { task in
            guard let procTask = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            Task { @MainActor in
                let mgr = BackupManager()
                procTask.expirationHandler = {
                    Task { @MainActor in mgr.stopBackup() }
                }
                mgr.startBackupNow(force: false, fromAutoTrigger: true)
                procTask.setTaskCompleted(success: true)
                mgr.scheduleBackgroundTasks()
            }
        }
    }
}

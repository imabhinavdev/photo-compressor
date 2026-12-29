package app.photocompressor.ui

import app.photocompressor.ui.video.VideoSetupScreen
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.photocompressor.model.JobKind
import app.photocompressor.ui.batch.BatchSetupScreen
import app.photocompressor.ui.home.HomeScreen
import app.photocompressor.ui.job.JobScreen
import app.photocompressor.ui.settings.SettingsScreen
import app.photocompressor.ui.single.SingleSetupScreen

/** Navigation routes. `job/{jobId}` takes a Long job id. */
object Routes {
    const val HOME = "home"
    const val SINGLE = "single"
    const val BATCH = "batch"
    const val VIDEO = "video"
    const val SETTINGS = "settings"
    const val JOB_ARG = "jobId"
    const val JOB = "job/{$JOB_ARG}"

    fun job(jobId: Long): String = "job/$jobId"
}

private const val ANIM_MS = 300

/**
 * App navigation graph. Back navigation uses the system back stack, so predictive back gestures animate
 * between destinations. Button-triggered pops are guarded with [dropUnlessResumed] so double taps can't pop
 * past the home screen.
 */
@Composable
fun AppNavHost(navController: NavHostController, modifier: Modifier = Modifier) {
    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
        enterTransition = {
            slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(ANIM_MS)) + fadeIn(tween(ANIM_MS))
        },
        exitTransition = { fadeOut(tween(ANIM_MS)) },
        popEnterTransition = { fadeIn(tween(ANIM_MS)) },
        popExitTransition = {
            slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(ANIM_MS)) + fadeOut(tween(ANIM_MS))
        },
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                onCompressPhoto = dropUnlessResumed { navController.navigate(Routes.SINGLE) { launchSingleTop = true } },
                onCompressMultiple = dropUnlessResumed { navController.navigate(Routes.BATCH) { launchSingleTop = true } },
                onCompressVideos = dropUnlessResumed { navController.navigate(Routes.VIDEO) { launchSingleTop = true } },
                onOpenSettings = dropUnlessResumed { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onOpenJob = { jobId -> navController.navigateToJob(jobId) },
            )
        }
        composable(Routes.SINGLE) {
            SingleSetupScreen(
                onBack = dropUnlessResumed { navController.popBackStackOrHome() },
                onJobStarted = { jobId ->
                    navController.navigate(Routes.job(jobId)) {
                        popUpTo(Routes.SINGLE) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(Routes.BATCH) {
            BatchSetupScreen(
                onBack = dropUnlessResumed { navController.popBackStackOrHome() },
                onJobStarted = { jobId ->
                    navController.navigate(Routes.job(jobId)) {
                        popUpTo(Routes.BATCH) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(Routes.VIDEO) {
            VideoSetupScreen(
                onBack = dropUnlessResumed { navController.popBackStackOrHome() },
                onJobStarted = { jobId ->
                    navController.navigate(Routes.job(jobId)) {
                        popUpTo(Routes.VIDEO) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = dropUnlessResumed { navController.popBackStackOrHome() })
        }
        composable(
            route = Routes.JOB,
            arguments = listOf(navArgument(Routes.JOB_ARG) { type = NavType.LongType }),
        ) { entry ->
            val jobId = entry.arguments?.getLong(Routes.JOB_ARG) ?: return@composable
            JobScreen(
                jobId = jobId,
                onBack = dropUnlessResumed { navController.popBackStackOrHome() },
                onCompressAnother = { kind, video ->
                    val route = when {
                        video -> Routes.VIDEO
                        kind == JobKind.SINGLE -> Routes.SINGLE
                        else -> Routes.BATCH
                    }
                    navController.navigate(route) {
                        popUpTo(Routes.JOB) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
    }
}

/**
 * Opens a job's progress/result screen (e.g. from a notification). Everything above home is replaced so Back
 * returns to the home screen; opening the job that is already shown does not stack a duplicate.
 */
fun NavController.navigateToJob(jobId: Long) {
    navigate(Routes.job(jobId)) {
        popUpTo(Routes.HOME)
        launchSingleTop = true
    }
}

/**
 * Opens the setup screen for photos shared from another app: the single-photo screen for one photo, the batch
 * screen for several (or for one photo while the batch screen is open, adding it to that selection). Like
 * [navigateToJob], everything above home is replaced.
 */
fun NavController.navigateToSharedPhotos(count: Int) {
    val onBatch = currentDestination?.route == Routes.BATCH
    navigate(if (count == 1 && !onBatch) Routes.SINGLE else Routes.BATCH) {
        popUpTo(Routes.HOME)
        launchSingleTop = true
    }
}

/** Opens the video setup screen for videos shared from another app. */
fun NavController.navigateToSharedVideos() {
    navigate(Routes.VIDEO) {
        popUpTo(Routes.HOME)
        launchSingleTop = true
    }
}

private fun NavController.popBackStackOrHome() {
    if (!popBackStack()) {
        navigate(Routes.HOME) { launchSingleTop = true }
    }
}

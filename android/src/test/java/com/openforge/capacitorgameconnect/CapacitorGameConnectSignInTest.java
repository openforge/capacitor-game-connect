package com.openforge.capacitorgameconnect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.util.Log;
import androidx.appcompat.app.AppCompatActivity;
import com.getcapacitor.PluginCall;
import com.google.android.gms.games.AuthenticationResult;
import com.google.android.gms.games.GamesSignInClient;
import com.google.android.gms.games.PlayGames;
import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

public class CapacitorGameConnectSignInTest {

    private MockedStatic<PlayGames> playGames;
    private MockedStatic<Log> log;
    private GamesSignInClient signInClient;
    private CapacitorGameConnect implementation;
    private RecordingCallback callback;

    @Before
    public void setUp() {
        AppCompatActivity activity = mock(AppCompatActivity.class);
        signInClient = mock(GamesSignInClient.class);
        log = mockStatic(Log.class);
        playGames = mockStatic(PlayGames.class);
        playGames.when(() -> PlayGames.getGamesSignInClient(activity)).thenReturn(signInClient);
        implementation = new CapacitorGameConnect(activity);
        callback = new RecordingCallback();
    }

    @After
    public void tearDown() {
        playGames.close();
        log.close();
    }

    @Test
    public void alreadyAuthenticatedResolvesWithoutPromptingAgain() {
        Task<AuthenticationResult> isAuthenticatedTask = completedTask(authResult(true));
        when(signInClient.isAuthenticated()).thenReturn(isAuthenticatedTask);

        implementation.signIn(mock(PluginCall.class), callback);

        assertEquals(1, callback.successCount);
        assertEquals("sign-in must not also be rejected", 0, callback.errors.size());
        verify(signInClient, never()).signIn();
    }

    @Test
    public void interactiveSignInThatAuthenticatesResolves() {
        Task<AuthenticationResult> isAuthenticatedTask = completedTask(authResult(false));
        when(signInClient.isAuthenticated()).thenReturn(isAuthenticatedTask);
        Task<AuthenticationResult> signInTask = completedTask(authResult(true));
        when(signInClient.signIn()).thenReturn(signInTask);

        implementation.signIn(mock(PluginCall.class), callback);

        assertEquals(1, callback.successCount);
        assertEquals("sign-in must not also be rejected", 0, callback.errors.size());
    }

    @Test
    public void interactiveSignInThatDoesNotAuthenticateRejects() {
        // signIn() completes successfully even when the player was not signed in
        // (cancelled prompt, wrong SHA-1 / project id); the result says so.
        Task<AuthenticationResult> isAuthenticatedTask = completedTask(authResult(false));
        when(signInClient.isAuthenticated()).thenReturn(isAuthenticatedTask);
        Task<AuthenticationResult> signInTask = completedTask(authResult(false));
        when(signInClient.signIn()).thenReturn(signInTask);

        implementation.signIn(mock(PluginCall.class), callback);

        assertEquals("sign-in must not be reported as successful", 0, callback.successCount);
        assertEquals("sign-in must be rejected exactly once", 1, callback.errors.size());
        assertTrue(callback.errors.get(0).contains("not authenticated"));
    }

    @Test
    public void interactiveSignInFailureRejectsOnceWithTheCause() {
        Task<AuthenticationResult> isAuthenticatedTask = completedTask(authResult(false));
        when(signInClient.isAuthenticated()).thenReturn(isAuthenticatedTask);
        Task<AuthenticationResult> signInTask = failedTask(new RuntimeException("8: internal error"));
        when(signInClient.signIn()).thenReturn(signInTask);

        implementation.signIn(mock(PluginCall.class), callback);

        assertEquals("sign-in must not be reported as successful", 0, callback.successCount);
        assertEquals("sign-in must be rejected exactly once", 1, callback.errors.size());
        assertEquals("8: internal error", callback.errors.get(0));
    }

    @Test
    public void failedAuthenticationCheckFallsBackToInteractiveSignIn() {
        Task<AuthenticationResult> isAuthenticatedTask = failedTask(new RuntimeException("check failed"));
        when(signInClient.isAuthenticated()).thenReturn(isAuthenticatedTask);
        Task<AuthenticationResult> signInTask = completedTask(authResult(true));
        when(signInClient.signIn()).thenReturn(signInTask);

        implementation.signIn(mock(PluginCall.class), callback);

        assertEquals(1, callback.successCount);
        assertEquals("sign-in must not also be rejected", 0, callback.errors.size());
    }

    private static AuthenticationResult authResult(boolean authenticated) {
        AuthenticationResult result = mock(AuthenticationResult.class);
        when(result.isAuthenticated()).thenReturn(authenticated);
        return result;
    }

    private static <T> Task<T> completedTask(T result) {
        return fakeTask(true, result, null);
    }

    private static <T> Task<T> failedTask(Exception exception) {
        return fakeTask(false, null, exception);
    }

    /**
     * A Task that has already finished: listeners run immediately, mirroring how
     * the Play Games tasks deliver their result on the main thread.
     */
    @SuppressWarnings("unchecked")
    private static <T> Task<T> fakeTask(boolean successful, T result, Exception exception) {
        Task<T> task = mock(Task.class);
        when(task.isComplete()).thenReturn(true);
        when(task.isSuccessful()).thenReturn(successful);
        when(task.getException()).thenReturn(exception);
        if (successful) {
            when(task.getResult()).thenReturn(result);
        } else {
            when(task.getResult()).thenThrow(new IllegalStateException("task failed", exception));
        }
        when(task.addOnCompleteListener(any(OnCompleteListener.class)))
            .thenAnswer(
                invocation -> {
                    ((OnCompleteListener<T>) invocation.getArgument(0)).onComplete(task);
                    return task;
                }
            );
        when(task.addOnSuccessListener(any(OnSuccessListener.class)))
            .thenAnswer(
                invocation -> {
                    if (successful) {
                        ((OnSuccessListener<T>) invocation.getArgument(0)).onSuccess(result);
                    }
                    return task;
                }
            );
        when(task.addOnFailureListener(any(OnFailureListener.class)))
            .thenAnswer(
                invocation -> {
                    if (!successful) {
                        ((OnFailureListener) invocation.getArgument(0)).onFailure(exception);
                    }
                    return task;
                }
            );
        return task;
    }

    private static class RecordingCallback implements SignInCallback {

        int successCount = 0;
        final List<String> errors = new ArrayList<>();

        @Override
        public void success() {
            successCount++;
        }

        @Override
        public void error(String message) {
            errors.add(message);
        }
    }
}

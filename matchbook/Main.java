package matchbook;

import matchbook.cli.TerminalMenu;
import matchbook.db.DatabaseManager;
import matchbook.service.AuthenticationService;
import matchbook.service.ExchangeService;

import java.util.Scanner;

/** Starts the application and closes resources in a predictable order. */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        DatabaseManager databaseManager = new DatabaseManager();
        ExchangeService exchangeService = null;
        int exitCode = 0;

        try (Scanner scanner = new Scanner(System.in)) {
            System.out.println("Starting MatchBook...");
            databaseManager.initialize();
            System.out.println("Database connected. Schema is ready.");

            AuthenticationService authenticationService =
                    new AuthenticationService(databaseManager);
            exchangeService = new ExchangeService(databaseManager);

            System.out.println("Matching engine started.\n");
            TerminalMenu terminalMenu = new TerminalMenu(
                    scanner, authenticationService, exchangeService);
            terminalMenu.start();
        } catch (Exception exception) {
            exitCode = 1;
            System.err.println("MatchBook could not start or continue: " + exception.getMessage());
            if (exception.getCause() != null) {
                System.err.println("Cause: " + exception.getCause().getMessage());
            }
            System.err.println("Check that MySQL Server is running, the matchbook database/user exist, "
                    + "and the database settings in the environment are correct.");
        } finally {
            if (exchangeService != null) {
                exchangeService.shutdown();
            }

            try {
                databaseManager.close();
            } catch (Exception exception) {
                System.err.println("Database close warning: " + exception.getMessage());
            }

            System.out.println("MATCHBOOK has shut down.");
        }

        // Return a failure code so the run script/terminal can detect startup errors.
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }
}

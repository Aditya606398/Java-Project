package matchbook;

import matchbook.cli.TerminalMenu;
import matchbook.db.DatabaseManager;
import matchbook.model.OrderSide;
import matchbook.service.AuthenticationService;
import matchbook.service.ExchangeService;
import matchbook.trader.AutomatedTrader;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        DatabaseManager databaseManager = new DatabaseManager();
        ExchangeService exchangeService = null;


        try (Scanner scanner = new Scanner(System.in)) {
            databaseManager.initialize();

            AuthenticationService authenticationService =
                    new AuthenticationService(databaseManager);

            exchangeService = new ExchangeService(databaseManager);

            TerminalMenu terminalMenu = new TerminalMenu(
                    scanner, authenticationService, exchangeService);

            terminalMenu.start();

        } catch (Exception exception) {
            System.out.println("Application error: " + exception.getMessage());
        } finally {
            if (exchangeService != null) {
                exchangeService.shutdown();
            }

            try {
                databaseManager.close();
            } catch (Exception exception) {
                System.out.println("Database close error: " + exception.getMessage());
            }

            System.out.println("MATCHBOOK has shut down.");
        }
    }
}

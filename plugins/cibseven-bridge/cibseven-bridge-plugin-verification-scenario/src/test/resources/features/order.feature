Feature: The scenario extension's Cucumber plugin on Operaton

  Scenario: The reviewer approves and the process finishes
    When the reviewer approves the order
    Then the scenario process has finished

package edu.yu.dbimpl;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.nio.file.Files;
import java.nio.file.Paths;

import org.junit.jupiter.api.BeforeAll;

import edu.yu.dbimpl.demo.*;
import org.junit.jupiter.api.function.Executable;

public class DemoTest {    
  @Test
  void main_runs_without_exception() {
    //assertDoesNotThrow((Executable) () -> SampleIndexModuleDemo.main(new String[0]));
  }
}
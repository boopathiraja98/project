package com.example.employee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;

class EmployeeControllerTest {

    private final EmployeeRepository repository = mock(EmployeeRepository.class);
    private final EmployeeController controller = new EmployeeController(repository);

    @Test
    void listReturnsAllEmployees() {
        when(repository.findAll()).thenReturn(List.of(new Employee("Asha", "DevOps")));

        List<Employee> result = controller.list();

        assertEquals("Asha", result.get(0).getName());
        assertEquals("DevOps", result.get(0).getRole());
    }

    @Test
    void createSavesEmployee() {
        when(repository.save(any(Employee.class))).thenAnswer(i -> i.getArgument(0));

        var response = controller.create(new EmployeeRequest("Ravi", "Developer"));

        assertEquals(201, response.getStatusCode().value());
        assertEquals("Ravi", response.getBody().getName());
    }

    @Test
    void deleteExistingEmployee() {
        when(repository.existsById(1L)).thenReturn(true);

        assertEquals(204, controller.delete(1L).getStatusCode().value());
        verify(repository).deleteById(1L);
    }

    @Test
    void deleteMissingEmployeeReturns404() {
        when(repository.existsById(9L)).thenReturn(false);

        assertEquals(404, controller.delete(9L).getStatusCode().value());
    }
}
